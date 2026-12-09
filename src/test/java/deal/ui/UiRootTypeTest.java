package deal.ui;

import java.nio.file.Path;
import java.util.Map;

public final class UiRootTypeTest {
    public static void main(String[] args) throws Exception {
        Path logicFile = Path.of("root/app.deal");
        String logic = "export class State {n: number;}";
        String pack = "export class Props {} export component Empty(props: Props): View;";
        for (String suffix : new String[]{"[]", " | null", "readonly-array"}) {
            String type = suffix.equals("readonly-array") ? "readonly app.State[]" : "app.State" + suffix;
            String view = "import * as app from \"./app\";import * as ui from \"./pack\";\n// @ui-root\n"
                    + "export view Root(state: " + type + "): View {ui.Empty()}";
            var checker = new UiChecker();
            try {
                checker.check(Path.of("root/view.dealui"), UiParser.parseViews(Path.of("root/view.dealui"), view),
                        logicFile, checker.parseDeal(logicFile, logic + UiCoreParityTest.INITIALIZER), Map.of("./pack", UiParser.parsePack(Path.of("root/pack"), pack)));
                throw new AssertionError("Root qualifier discarded: " + type);
            } catch (UiDiagnostic error) {
                if (!error.code().equals("UI2004") || !error.actual().contains("State")) throw error;
            }
        }
        Path directory=java.nio.file.Files.createTempDirectory("ui-root-binding-");
        Path app=directory.resolve("index.deal");
        java.nio.file.Files.writeString(app,logic);
        for(String specifier:new String[]{"./index","./index.deal","."}) {
            String view="import * as renamed from \""+specifier+"\";import * as ui from \"./pack\";\n// @ui-root\nexport view Root(state: renamed.State): View {ui.Empty()}";
            var checker=new UiChecker();
            var checked=checker.check(directory.resolve("view.dealui"),UiParser.parseViews(directory.resolve("view.dealui"),view),app,checker.parseDeal(app,logic + UiCoreParityTest.INITIALIZER),Map.of("./pack",UiParser.parsePack(directory.resolve("pack"),pack)));
            if(!checked.rootStateType().equals("State"))throw new AssertionError("Root alias not selected: "+specifier);
        }
        String unqualified="import * as ui from \"./pack\";\n// @ui-root\nexport view Root(state: State): View {ui.Empty()}";
        var unqualifiedChecker=new UiChecker();
        unqualifiedChecker.check(directory.resolve("view.dealui"),UiParser.parseViews(directory.resolve("view.dealui"),unqualified),app,unqualifiedChecker.parseDeal(app,logic + UiCoreParityTest.INITIALIZER),Map.of("./pack",UiParser.parsePack(directory.resolve("pack"),pack)));
        java.nio.file.Files.writeString(directory.resolve("other.deal"),"export class State {n: number;}");
        for(String specifier:new String[]{"./other","./missing"}) {
            String view="import * as renamed from \""+specifier+"\";import * as ui from \"./pack\";\n// @ui-root\nexport view Root(state: renamed.State): View {ui.Empty()}";
            var checker=new UiChecker();
            UiCoreParityTest.expect("UI2004",()->checker.check(directory.resolve("view.dealui"),UiParser.parseViews(directory.resolve("view.dealui"),view),app,checker.parseDeal(app,logic + UiCoreParityTest.INITIALIZER),Map.of("./pack",UiParser.parsePack(directory.resolve("pack"),pack))));
        }
        String foreignInitializer = "import * as other from \"./other\";\n" + logic
                + "\nexport function initialState(): other.State { return {n: 0}; }";
        var foreignChecker = new UiChecker();
        UiCoreParityTest.expect("UI2062", () -> foreignChecker.check(directory.resolve("view.dealui"),
                UiParser.parseViews(directory.resolve("view.dealui"), unqualified), app,
                foreignChecker.parseDeal(app, foreignInitializer),
                Map.of("./pack", UiParser.parsePack(directory.resolve("pack"), pack))));
        System.out.println("UiRootTypeTest: exact checked application root, aliases/indexes and qualifiers");
    }
}
