package deal.ui;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class UiPresenceTest {
    private static final Path FILE = Path.of("root/view.dealui");
    private static final Path APP = Path.of("root/app.deal");
    private static final String LOGIC = """
            export class Row { optional?: number; required: number; }
            export class State {
                optional?: number;
                nullable: number | null;
                missing: number | undefined;
                row: Row | null;
                records: Record<string, string>;
            }
            """ + UiCoreParityTest.INITIALIZER;
    private static final Map<String, UiModel.PackModule> PACKS = Map.of("./pack", UiParser.parsePack(Path.of("root/pack"),
            "export class Props {value: boolean;}export component Data(props: Props): View;"));

    public static void main(String[] args) {
        for (String operand : List.of("has(state.optional)", "has(state.nullable)", "has(state.missing)",
                "has(state.records.entry)", "has(value)")) {
            boolean valid = operand.equals("has(state.optional)") || operand.equals("has(state.records.entry)");
            for (String template : List.of("!(%s)", "true && %s", "%s || false", "!((true && %s) === false)", "%s"))
                check(template.formatted(operand), operand, valid);
        }
        check("state.row !== null && has(state.row.optional)", "has(state.row.optional)", true);
        check("state.row === null || has(state.row.optional)", "has(state.row.optional)", true);
        check("state.row !== null && has(state.row.required)", "has(state.row.required)", false);
        System.out.println("UiPresenceTest: all has sites use checked receivers and require optional fields or Record entries");
    }

    private static void check(String expression, String operand, boolean valid) {
        String body = operand.equals("has(value)")
                ? "Helper(value: state.missing)} view Helper(value: number | undefined): View {ui.Data(value: " + expression + ")}"
                : "ui.Data(value: " + expression + ")}";
        String source = "import * as app from \"./app\";import * as ui from \"./pack\";\n// @ui-root\nexport view Root(state: app.State): View {" + body;
        var checker = new UiChecker();
        try {
            checker.check(FILE, UiParser.parseViews(FILE, source), APP, checker.parseDeal(APP, LOGIC), PACKS);
            if (!valid) throw new AssertionError("Accepted " + expression);
        } catch (UiDiagnostic error) {
            if (valid || !error.code().equals("UI2017")) throw error;
            var range = error.withSources(Map.of(FILE.toString(), source)).diagnostics().getFirst().range();
            if (!source.substring(range.startScalarOffset(), range.endScalarOffset()).equals(operand))
                throw new AssertionError("Expected range of " + operand + ", got " + range);
        }
    }
}
