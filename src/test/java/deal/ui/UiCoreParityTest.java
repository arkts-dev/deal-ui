package deal.ui;

import java.nio.file.Path;
import java.util.Map;

/** Regression contracts absent from the original primitive-only differential matrix. */
public final class UiCoreParityTest {
    private static final Path ROOT = Path.of("/candidate");
    // Type-check-only fixtures need a valid signature, not a constructible default for every type.
    static final String INITIALIZER = "\nexport function initialState(): State { throw {name: \"Fixture\", message: \"Not executed\"}; }";
    private UiCoreParityTest() {}
    public static void main(String[] args) {
        rejects("null | undefined", "undefined");
        rejects("undefined | null", "null");
        rejects("(null | undefined)[]", "readonly (number | undefined)[]");
        String logic = "export class State {a: null | undefined; b: number | undefined;}";
        expect("UI2020", () -> check(logic, "ui.Data(value: state.a === state.b)", "boolean", ""));
        check("export class State {a: (unknown | null)[];}", "H(v: state.a)", "number", "view H(v: unknown[]): View {ui.Data(value: 0)}");
        check("export class State {a?: unknown; b: unknown;}", "ui.Data(value: state.a === state.b)", "boolean", "");
        for (String bad : new String[]{"number | null | null", "null | number | null", "unknown | undefined | undefined", "null | null"})
            expect("UI1007", () -> UiParser.parseViews(ROOT.resolve("bad.dealui"), "view H(v: " + bad + "): View {}"));
        var functions = new UiChecker().parseDeal(ROOT.resolve("functions.deal"), "export class State {a: () => number; b: () => number;}");
        if (!functions.classes().get("State").fields().get("a").type().equals(functions.classes().get("State").fields().get("b").type()))
            throw new AssertionError("Source locations leaked into function types");
        check("export class State {a: (x: number) => number;}", "H(v: state.a)", "boolean", "view H(v: (other: number) => number): View {ui.Data(value: v === v)}");
        check("export class State {text: string;}", "ui.Data(value: state.text.length)", "number", "");
        check("export class State {table: Record<string, unknown>;}", "ui.Data(value: state.table.entry)", "unknown", "");
        check("export class State {error: Error;}", "ui.Data(value: state.error.message)", "string", "");
        check("export class State {table: Record<string, string>;}", "ui.Data(value: has(state.table.entry))", "boolean", "");
        expect("UI2004", () -> check("class State {}", "ui.Data(value: 0)", "number", ""));
        expect("UI2004", () -> check("class Hidden {} export class State {a: Hidden;}", "H(v: state.a)", "number", "view H(v: app.Hidden): View {ui.Data(value: 0)}"));
        expect("UI2031", () -> check("export class State {} export class Go {}", "H(v: 1, a: action app.Go {})", "number", "view H(v: unknown, a: Action): View {ui.Data(value: v)}"));
        for (String invalid : new String[]{"Bogus", "() => Bogus"})
            expect("UI2025", () -> check("export class State {}", "ui.Data(value: 0)", invalid, ""));
        for (String invalid : new String[]{"void", "never", "(x: number, x: number) => number"})
            expect("UI1007", () -> check("export class State {}", "ui.Data(value: 0)", invalid, ""));
        expect("UI1007", () -> check("export class State {}", "ui.Data(value: 0)", "() => (void | null)", ""));
        expect("UI1007", () -> check("export class State {}", "ui.Data(value: 0)", "(v: void) => number", ""));
        expect("UI1007", () -> check("export class State {x: number | null | null;}", "ui.Data(value: 0)", "number", ""));
        expect("UI1010", () -> check("export class State {}", "ui.Data(value: 0)", "number", "view Bad(v: number, v: number): View {ui.Data(value: 0)}"));
        expect("UI1010", () -> UiParser.parsePack(ROOT.resolve("error.pack"), "export class Error {}"));
        expect("UI1010", () -> UiParser.parsePack(ROOT.resolve("bad.pack"), "export class Props {x: number; x: string;}"));
        expect("UI2036", () -> check("export class State {}export class Other {}export class Go {}\n// @ui-update\nexport function go(s: Other, a: Go): Other {return s;}", "ui.Data(value: 0)", "number", ""));
        typeEnvironmentOmitsExecutableDeclarations();
        checkedAnnotationContexts();
        checkedModuleSignatures();
        System.out.println("UiCoreParityTest: core compatibility, members, declarations and root-state handlers");
    }
    private static void typeEnvironmentOmitsExecutableDeclarations() {
        var checker = new UiChecker();
        var file = ROOT.resolve("app.deal");
        String logic = "class Item { value?: string; } export class State { items: readonly Item[]; } "
                + "export function helper(): string { return \"body\"; } " + INITIALIZER;
        checker.parseDeal(file, logic);
        var app = checker.sourceSnapshot().modules().get(file.toString());
        String declarations = UiSemanticContext.typeEnvironment(app.ast());
        if (declarations.contains("function") || declarations.contains("body"))
            throw new AssertionError("Executable declarations leaked into the view type environment");
        check(logic.substring(0, logic.length() - INITIALIZER.length()),
                "ui.Data(value: state.items.length)", "number", "");
        expect("E5003", () -> check("export class State {} function broken(): number { return \"wrong\"; }",
                "ui.Data(value: 0)", "number", ""));
    }
    private static void checkedAnnotationContexts() {
        var app=ROOT.resolve("app.deal");
        var foreign=ROOT.resolve("nested/app.deal");
        var source=deal.amend.SourceAnalysis.check(Map.of(
                app.toString(),"export class State {} export class Action {} class Hidden {}",
                foreign.toString(),"export class State {}"),UiCheckedSource.CLOSED);
        var annotations=new UiCheckedSource.Annotations(source);
        var imports=Map.of("app","./app");
        var view=ROOT.resolve("view.dealui");
        var state=annotations.select(view,imports,"app.State");
        if (!deal.types.Types.equals(state.type(),UiCheckedSource.localClass(source,app,"State"))
                || !deal.types.Types.equals(annotations.select(view,imports,"app.Action").type(),UiCheckedSource.localClass(source,app,"Action"))
                || !annotations.select(view,imports,"app.Hidden").missingExport())
            throw new AssertionError("Shared checked import context lost export facts");
        var other=annotations.select(foreign.resolveSibling("view.dealui"),imports,"app.State");
        if (deal.types.Types.equals(state.type(),other.type())
                || !deal.types.Types.equals(other.type(),UiCheckedSource.localClass(source,foreign,"State")))
            throw new AssertionError("Relative import contexts were conflated");
    }
    private static void checkedModuleSignatures() {
        var checker = new UiChecker();
        var file = ROOT.resolve("app.deal");
        checker.parseDeal(file, """
            class PrivateState {}
            function read(value: PrivateState): PrivateState {
                let shadow = (read: string): string => read;
                return value;
            }
            """);
        var source = checker.sourceSnapshot();
        var state = UiCheckedSource.localClass(source,file,"PrivateState");
        var signature = UiCheckedSource.functionSignature(source.modules().get(file.toString()),"read");
        if (!(state instanceof deal.types.Type.Class) || !signature.paramTypes().equals(java.util.List.of(state))
                || !signature.returnType().equals(state))
            throw new AssertionError("Module signature lost its checked nominal declaration");
        if (UiCheckedSource.localClass(source,file,"Error") != deal.types.Type.Error.INSTANCE)
            throw new AssertionError("Intrinsic Error is not an application declaration");
    }
    private static void rejects(String from, String to) {
        expect("UI2031", () -> check("export class State {a: " + from + ";}", "H(v: state.a)", "number",
                "view H(v: " + to + "): View {ui.Data(value: 0)}"));
    }
    static void check(String logic, String body, String prop, String helpers) {
        String view = "import * as app from \"./app\"; import * as ui from \"./pack\";\n// @ui-root\nexport view Root(state: app.State): View {" + body + "}" + helpers;
        var checker = new UiChecker();
        checker.check(ROOT.resolve("view.dealui"), UiParser.parseViews(ROOT.resolve("view.dealui"), view),
                ROOT.resolve("app.deal"), checker.parseDeal(ROOT.resolve("app.deal"), logic + INITIALIZER),
                Map.of("./pack", UiParser.parsePack(ROOT.resolve("pack.dealui-pack"), "export class Props {value: " + prop + ";}export component Data(props: Props): View;")));
    }
    static void expect(String code, Runnable action) {
        try { action.run(); throw new AssertionError("Expected " + code); }
        catch (UiDiagnostic failure) { if (!failure.code().equals(code)) throw failure; }
    }
}
