package deal.ui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Immutable UI boundaries, not a ban on mutable core DEAL or read-only builtins. */
public final class UiBorrowedValuesTest {
    private static int checks;
    private static final String PREFIX = "export class Item { n: number; }\n"
            + "export class State { xs: Item[]; ns: number[]; flag: boolean; raw: unknown; table: Record<string, unknown>; }\n"
            + "export class Go {}\n";
    private static String source(String body) {
        return PREFIX + "// @ui-update\nexport function update(state: State, action: Go): State { " + body + " return state; }\n";
    }
    private static void reject(String body) {
        try { new UiChecker().parseDeal(Path.of("borrow.deal"), source(body)); }
        catch (UiDiagnostic error) {
            if (!List.of("UI2050", "UI2051").contains(error.code())) throw error;
            checks++; return;
        }
        throw new AssertionError("Borrow escape admitted: " + body);
    }
    private static void accept(String body) {
        new UiChecker().parseDeal(Path.of("borrow.deal"), source(body)); checks++;
    }
    private static void returnedClosure() {
        var source = UiCheckedSource.check(Path.of("return.deal"), "function f(a: number[]): number[] { return a; }", java.util.Map.of(), new java.util.HashMap<>(), (a,b,c) -> {});
        var revision = source.revision();
        var root = new deal.amend.HeapRoot.Binding(new deal.amend.BindingRef(revision, "return.deal", 1));
        var paths = new java.util.ArrayList<deal.amend.AccessPath>();
        for (int i=0; i<128; i++) paths.add(new deal.amend.AccessPath(new deal.amend.HeapRoot.Binding(new deal.amend.BindingRef(revision,"return.deal",i+2)),List.of()));
        var start = new deal.amend.AccessPath(root,List.of());
        var aliases = new java.util.LinkedHashSet<deal.amend.Alias>();
        var at = new deal.amend.NodeRef<>(revision,"return.deal",0);
        for (int i=0;i<paths.size();i++) {
            var parent = i==0?start:paths.get(i-1);
            aliases.add(new deal.amend.Alias(at,new deal.amend.AccessPath(parent.root(),List.of(new deal.amend.PathStep.Element())),java.util.Set.of(paths.get(i))));
        }
        aliases.add(new deal.amend.Alias(at,paths.getLast(),java.util.Set.of(start)));
        var expected=new java.util.HashSet<>(paths); expected.add(start);
        var summary=new deal.amend.EffectSummary(java.util.Set.of(),java.util.Set.of(),java.util.Set.of(),java.util.Set.of(),java.util.Set.of(start),aliases,java.util.Set.of());
        if(!UiCheckedSource.returnedPaths(summary).equals(expected))throw new AssertionError("Transitive returned aliases including cycles");
        checks++;
    }
    public static void main(String[] args) throws Exception {
        returnedClosure();
        for (String body : List.of(
                "state.ns.push(9);", "state.ns.pop();", "state.ns.splice(0, 1);",
                "for (let i: number = 0; i < state.ns.length; i++) state.ns[i] = 9;",
                "for (let i: number = 0; i < 1; state.ns[0]++) { i++; }",
                "let xs: number[]; xs = state.ns; for (let i = 0; i < 1; i++) xs[i] = 9;",
                "let xs = state.flag ? state.ns : state.ns; xs[0] = 9;",
                "let held: number[]=[]; try {held=state.ns; throw {name:\"X\",message:\"x\"};} catch(e) {held[0]=9;}",
                "let clean=(xs:number[]):void=>{xs[0]=9;}; clean(state.ns);",
                "let held:number[]=[]; while(state.flag) {if(state.flag) {held=state.ns; break;} held=[];} held[0]=9;",
                "let n = state.flag ? (state.ns[0] = 9) : 0;",
                "let xs = state.flag ? state.xs : []; xs[0].n = 99;",
                "let get = (): Item[] => state.xs; let xs = get(); xs[0].n = 99;",
                "let get = (): Item[] => state.xs; get()[0].n = 99;",
                "let item = state.xs.find((x: Item): boolean => true); (item as Item).n = 99;",
                "let xs = state.xs.slice(); xs[0].n = 99;",
                "let xs = state.xs.filter((x: Item): boolean => true); xs[0].n = 99;",
                "state.xs.some((x: Item): boolean => { x.n = 99; return true; });",
                "let xs: Item[] = []; xs.push(state.xs[0]); xs[0].n = 99;",
                "state.xs.toSorted((a: Item, b: Item): number => { b.n = 99; return 0; });",
                "state.ns.every((n: number, i: number, xs: number[]): boolean => { xs[0] = 99; return true; });")) reject(body);
        for (String body : List.of(
                "let n = Number.isFinite(state.raw);", "let n = Number.isNaN(state.raw);",
                "let keys = Object.keys(state.table); keys[0] = \"local\";",
                "let json = JSON.stringify(state.table);", "let text = String(state.ns.length);",
                "let xs = state.ns.slice(); xs[0] = 9;",
                "let held:number[]=[]; if(state.flag) {held=state.ns; return state;} held[0]=9;",
                "let held:number[]=[]; try {held=[]; throw {name:\"X\",message:\"x\"};} catch(e) {held[0]=9;}",
                "let xs: number[]; xs = []; for (let i = 0; i < 3; i++) xs.push(i);",
                "const ready = typeof state.raw === \"number\"; if (ready) { let n: number = state.raw; }",
                "let xs: Item[] = []; xs.push({n: 1}); xs.pop(); xs.splice(0, 1);",
                "let n = state.ns.find((x: number): boolean => true);",
                "let found = state.xs.some((x: Item): boolean => x.n === 1);")) accept(body);
        String helper = PREFIX + "function alias(s: State): Item[] { return s.flag ? s.xs : []; }\n"
                + "// @ui-update\nexport function update(state: State, action: Go): State { let xs = alias(state); xs[0].n = 99; return state; }";
        try { new UiChecker().parseDeal(Path.of("helper.deal"), helper); throw new AssertionError("helper alias escaped"); }
        catch (UiDiagnostic error) { if (!error.code().equals("UI2050")) throw error; checks++; }

        String shadowed=PREFIX+"function clean(xs:number[]):void {}\n// @ui-update\nexport function update(state:State,action:Go):State {let clean=(xs:number[]):void=>{xs[0]=9;}; clean(state.ns); return state;}";
        try { new UiChecker().parseDeal(Path.of("shadowed.deal"),shadowed); throw new AssertionError("shadowed mutation admitted"); }
        catch(UiDiagnostic error) { if(!error.code().equals("UI2050")) throw error; checks++; }

        // Shadowing parameter spellings must not replace the handler's borrowed roots.
        accept("let helper = (state: State, action: Go): State => { state.ns[0] = 9; return state; };");
        reject("let helper = (state: State, action: Go): State => state; state.ns[0] = 9;");

        // A checked but unverified host boundary stays rejected and identifies the
        // owning handler and the exact core unknown, rather than a generic purity error.
        Path external = Files.createTempDirectory("ui-borrow-external-");
        Files.writeString(external.resolve("deal.json"), "{\"languageVersion\":\"1.6\",\"moduleRoots\":[\".\"],\"externals\":{\"host/check\":{\"declaration\":\"check.d.deal\"}}}");
        Files.writeString(external.resolve("check.d.deal"), "export function inspect(value: number[]): number;");
        Path externalApp = external.resolve("main.deal");
        Files.writeString(externalApp, "import * as host from \"host/check\";\n" + source("let n = host.inspect(state.ns);"));
        try {
            new UiChecker().parseDeal(externalApp, Files.readString(externalApp));
            throw new AssertionError("Unverified reference-bearing host boundary admitted");
        } catch (UiDiagnostic error) {
            if (!error.code().equals("UI2051") || !error.getMessage().contains("'update'")
                    || !error.getMessage().contains("UNRESOLVED_CALL at host.inspect(state.ns)")) throw error;
            checks++;
        }

        // The host can explicitly attest to the memory behavior of one external declaration.
        var checker = new UiChecker();
        checker.externalMemory(java.util.Map.of("host/check.d.deal", java.util.Map.of(
                "inspect", deal.amend.EffectAnalysis.ExternalMemory.READ_ONLY)));
        checker.parseDeal(externalApp, Files.readString(externalApp));
        checks++;
        try {
            checker.parseDeal(externalApp, Files.readString(externalApp).replace("return state;", "state.ns[0] = 2; return state;"));
            throw new AssertionError("External memory contract hid a borrowed write");
        } catch (UiDiagnostic error) {
            if (!error.code().equals("UI2050")) throw error;
            checks++;
        }

        // Compile and execute the safe reads against actual core DEAL, not just the UI analyzer.
        String body = "let finite = Number.isFinite(state.raw); let nan = Number.isNaN(state.raw); "
                + "let keys = Object.keys(state.table); let json = JSON.stringify(state.table); "
                + "let text = String(state.ns.length); let xs = state.ns.slice(); xs[0] = 9;";
        accept(body);
        Path project = Files.createTempDirectory("ui-borrow-values-");
        Files.writeString(project.resolve("deal.json"), "{\"languageVersion\":\"1.6\",\"moduleRoots\":[\".\"]}");
        Files.writeString(project.resolve("main.deal"), UiSourceGenerator.compilerSource(source(body))
                + "export function proof(): number { let s: State = {xs: [{n: 1}], ns: [1], flag: true, raw: 1, table: {a: 1}}; "
                + "let next = update(s, {}); return next.ns[0]; }\nexport function main(): void { return; }\n");
        if (UiCheckpointCompiler.compile(project.resolve("main.deal"), project.resolve("out"), project.resolve("diagnostics.json")) != 0)
            throw new AssertionError(Files.readString(project.resolve("diagnostics.json")));
        Process node = new ProcessBuilder("node", "-e", "const e=require(process.argv[1]);require('node:assert/strict').equal(e.proof.$f(),1)",
                project.resolve("out/main.js").toString()).inheritIO().start();
        if (node.waitFor() != 0) throw new AssertionError("Safe borrowed reads execution failed");
        checks++;
        System.out.println("UiBorrowedValuesTest: " + checks + " checks passed");
    }
}
