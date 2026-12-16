package deal.ui;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTextField;
import java.awt.Component;
import java.awt.Container;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class UiFrameworkTest {
    private static int passed;
    private UiFrameworkTest() {}

    public static void main(String[] args) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        numericLiteralRoundTrip(root);
        Path outputs = root.resolve("build/test-outputs");
        recreate(outputs);
        compileFrameworkGuide(root, outputs.resolve("framework-guide"));
        UiCompiler compiler = new UiCompiler(fsRoot());
        UiCompiler.Result result = compiler.compile(root.resolve("examples/museum/gallery.dealui"), outputs.resolve("gallery"));
        compiler.build(result, runtimeClasses());
        String generated = Files.readString(result.outputDirectory().resolve("deal/ui_application.deal"));
        check(generated.contains("function view_Gallery"), ".dealui lowers to DEAL view functions");
        check(generated.contains("function nextState"), "closed transitions are generated in DEAL");
        check(generated.contains("reconcile.plan(") && Files.readString(result.outputDirectory().resolve("deal/framework/ui/reconcile.deal")).contains("function plan"), "DEAL reconciliation links through its ordinary provider module");
        check(!Files.readString(root.resolve("src/main/java/deal/ui/UiProgramRuntime.java")).contains("java.lang.reflect"), "runtime has no reflection");

        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader loader = new ChildFirstLoader(new java.net.URL[]{result.outputDirectory().resolve("classes").toUri().toURL()}, UiFrameworkTest.class.getClassLoader())) {
            Thread.currentThread().setContextClassLoader(loader);
            UiBridge bridge = Main.bridge(result, loader);
            try (UiProgramRuntime runtime = new UiProgramRuntime(bridge, bridge.title(), bridge.rendererBindings())) {
                check(runtime.stateSnapshot().get("title").equals("Gallery"), "DEAL supplies initial state");
                check(texts(runtime.tree()).containsAll(List.of("Gallery", "A focused collection for thoughtful discovery", "FEATURED WORK", "0", "Details are hidden", "The Starry Night")), "DEAL-generated tree evaluates composition and control flow");
                check(!runtime.tree().children().get(0).children().get(0).identity().equals(runtime.tree().children().get(0).children().get(1).identity()), "custom view identities include call sites");
                JComponent component = runtime.renderer().componentForTesting(runtime.tree());
                JComponent firstItem = named(component, "ui.Text", "The Starry Night");
                JTextField input = input(component);
                input.setText("Modern Gallery");
                input.postActionEvent();
                runtime.awaitActions();
                check(runtime.stateSnapshot().get("title").equals("Modern Gallery"), "payload action is constructed by generated DEAL");
                button(runtime.renderer().componentForTesting(runtime.tree()), "Toggle details").doClick();
                runtime.awaitActions();
                check(runtime.stateSnapshot().get("expanded").equals(true), "closed DEAL dispatch commits update");
                JComponent second = runtime.renderer().componentForTesting(runtime.tree());
                check(firstItem != null && named(second, "ui.Text", "The Starry Night") != null, "keyed content remains equivalent after atomic replacement");
                check(named(second, "ui.Text", "Details are visible") != null, "DEAL create operations materialize new subtrees");
                button(second, "Increment").doClick();
                button(second, "Increment").doClick();
                runtime.awaitIdle();
                check(((Double) runtime.stateSnapshot().get("count")) >= 1L, "overlapping post-commit effects return through the DEAL queue");
                check(runtime.renderer().lastApplyOnEdt(), "patches apply on EDT");
                long disposed = runtime.renderer().disposedComponents();
                button(runtime.renderer().componentForTesting(runtime.tree()), "Toggle details").doClick();
                runtime.awaitActions();
                check(runtime.renderer().disposedComponents() > disposed, "lost structural identity disposes retained resources");
            }
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }

        expect("UI2037", source(root).replace("view Header(title: string): View {\n  ui.Text(value: title)\n}", "view Header(title: string): View {}"));
        expect("UI2037", source(root).replace("  ui.Card() {", "  ui.Text(value: state.title)\n  ui.Card() {"));
        expect("UI2037", source(root).replace("view Header(title: string): View {\n  ui.Text(value: title)\n}", "view Header(title: string): View { When(true) { ForEach(state.items, item: app.Item, key: item.id) { ui.Text(value: item.title) } } Else { ui.Text(value: title) } }"));
        expect("UI2012", source(root).replace("ui.Card()", "ui.Unknown()"));
        expect("UI2029", source(root).replace("ui.Text(value: title)", "ui.Text(label: title)"));
        expect("UI2031", source(root).replace("ui.IntText(value: state.count)", "ui.IntText(value: state.title)"));
        expect("UI2015", source(root).replace("key: item.id", "key: item"));
        expect("UI1014", source(root).replace("When(state.expanded)", "ui.When(state.expanded)"));
        expect("UI1014", source(root).replace("ForEach(state.items", "ui.ForEach(state.items"));
        expect("UI1015", source(root).replace("ui.Text(value: title)", "ui.Text(value: state.expanded ? title : \"Hidden\")"));
        expect("UI2005", source(root), deal(root).replace("// @ui-update\nexport function toggleDetails", "export function toggleDetails"));
        previewReachabilityMode(root);
        borrowedHandlerContracts(root);
        typedChildrenContracts(root);
        compilePolicyOnlyCancellation(root, outputs, compiler);
        expect("UI2040", source(root), deal(root) + "\nexport class EffectCommand { operation: string ; key: string ; delayMillis: number ; cancellationMode: string ; }\n// @ui-effect-policy\nexport function orphanPolicy(state: GalleryState, action: ToggleDetails): EffectCommand { return { operation: \"start\" ,key: \"test\", delayMillis: 0, cancellationMode: \"replace\"}; }\n");
        expectPack("UI2026", pack(root).replace("spacing?: Space;", "spacing: Space = missing.token;"));
        expect("UI2013", source(root).replace("spacing: ui.spaceMd", "spacing: null"));
        typedPayloadContracts(root, outputs, compiler);
        dependencyStaging(root, outputs);
        rootDirectoryImport(outputs, compiler);
        escapedPackMetadata(outputs, compiler);
        presentationValues(outputs, compiler);
        callbackValueCapture(root, outputs, compiler);
        computedPropLowering(outputs, compiler);
        storageHostCompilation(outputs, compiler);
        portableBridge(root, outputs, compiler);
        rowBindings(outputs, compiler);
        fractionalKeys(outputs, compiler);
        compileSemanticExamples(root, outputs, compiler);
        System.out.println("Passed: " + passed);
    }

    private static void escapedPackMetadata(Path outputs, UiCompiler compiler) throws Exception {
        Path fixture = outputs.resolve("escaped-metadata");
        Files.createDirectories(fixture);
        String version = "v1\nv2\r\t\b\f\"\\";
        Files.writeString(fixture.resolve("app.deal"), "export class State {} export function initialState(): State {return {};}");
        Files.writeString(fixture.resolve("pack.dealui-pack"), "pack version " + UiSemanticContext.quote(version) + "; export class Props {} export component Empty(props: Props): View {capability \"renderer.test.empty\";}");
        Files.writeString(fixture.resolve("view.dealui"), "import * as app from \"./app\"; import * as ui from \"./pack.dealui-pack\";\n// @ui-root\nexport view Root(state: app.State): View {ui.Empty()}");
        var result = compiler.compile(fixture.resolve("view.dealui"), outputs.resolve("escaped-metadata-output"), UiCompiler.Target.PORTABLE);
        compiler.build(result, runtimeClasses());
        try (var loader = new java.net.URLClassLoader(new java.net.URL[]{result.outputDirectory().resolve("classes").toUri().toURL()}, UiPortableBridge.class.getClassLoader())) {
            var bridge = (UiPortableBridge) loader.loadClass(result.bridgeClass()).getConstructor().newInstance();
            check(version.equals(bridge.checkedMetadata().packVersions().get("./pack.dealui-pack")), "generated Java metadata preserves decoded control characters, quotes and slashes");
        }
    }

    private static void rootDirectoryImport(Path outputs, UiCompiler compiler) throws Exception {
        Path fixture = outputs.resolve("root-directory");
        Files.createDirectories(fixture.resolve("app"));
        Files.writeString(fixture.resolve("app/index.deal"), "export class State {} export function initialState(): State {return {};}");
        Files.writeString(fixture.resolve("pack.dealui-pack"), "export class Props {} export component Empty(props: Props): View {capability \"renderer.test.empty\";}");
        Files.writeString(fixture.resolve("view.dealui"), "import * as app from \"./app\"; import * as ui from \"./pack\";\n// @ui-root\nexport view Root(state: app.State): View {ui.Empty()}");
        var result = compiler.compile(fixture.resolve("view.dealui"), outputs.resolve("root-directory-output"), UiCompiler.Target.PORTABLE);
        check(result.dealSource().equals(fixture.resolve("app/index.deal")), "root application import uses core directory-index resolution");
        compiler.build(result, runtimeClasses());
        check(Files.isRegularFile(result.outputDirectory().resolve("classes/" + result.bridgeClass() + ".class")), "directory-import bundle builds");
    }

    private static void numericLiteralRoundTrip(Path root) {
        Path file = root.resolve("numeric-literals.dealui");
        for (String value : List.of("9.99999999E8", "1.0E8", "1e+8", "1e-8", "0.0", "1.7976931348623157E308")) {
            String source = "export view Main(): View { ui.IntField(value: " + value + ") }";
            UiModel.ViewModule parsed = UiParser.parseViews(file, source);
            check(parsed.views().size() == 1, "canonical finite numeric spelling reparses: " + value);
        }
        for (String value : List.of("1e", "1e+", "1e-", "1e999")) {
            try {
                UiParser.parseViews(file, "export view Main(): View { ui.IntField(value: " + value + ") }");
                throw new AssertionError("Invalid numeric literal admitted: " + value);
            } catch (UiDiagnostic expected) { check(expected.code().equals("UI1006"), "numeric spelling rejects with source diagnostic: " + value); }
        }
    }

    private static void compilePolicyOnlyCancellation(Path root, Path outputs, UiCompiler compiler) throws Exception {
        Path fixture = outputs.resolve("policy-only");
        Files.createDirectories(fixture);
        Path logic = fixture.resolve("policy-only.deal");
        Path pack = fixture.resolve("policy-only.dealui-pack");
        Path view = fixture.resolve("policy-only.dealui");
        Files.writeString(logic, "export class State { status: string ; }\nexport class Cancel {}\nexport class EffectCommand { operation: string ; key: string ; delayMillis: number ; cancellationMode: string ; }\nexport function initialState(): State { return {status: \"idle\"}; }\n// @ui-update\nexport function cancel(state: State, action: Cancel): State { return { status: \"cancelled\" }; }\n// @ui-effect-policy\nexport function cancelPolicy(state: State, action: Cancel): EffectCommand { return { operation: \"cancel\", cancellationMode: \"interrupt\" ,key: \"work\", delayMillis: 0}; }\nexport function main(): void { return; }\n");
        Files.writeString(pack, "export class Props { text: string = \"\"; onClick?: Action; }\nexport component Button(props: Props): View { event onClick; capability \"renderer.swing.button\"; }\n");
        Files.writeString(view, "import * as app from \"./policy-only\";\nimport * as ui from \"./policy-only.dealui-pack\";\n// @ui-root\nexport view PolicyOnly(state: app.State): View { ui.Button(text: \"Cancel\", onClick: action app.Cancel {}) }\n");
        UiCompiler.Result result = compiler.compile(view, outputs.resolve("policy-only-output"));
        compiler.build(result, runtimeClasses());
        String generated = Files.readString(result.outputDirectory().resolve("deal/ui_application.deal"));
        check(generated.contains("app.cancelPolicy") && !generated.contains("app.cancel(state, action"), "policy-only cancellation is generated without an effect body");
    }

    private static void portableBridge(Path root, Path outputs, UiCompiler compiler) throws Exception {
        UiCompiler.Result result = compiler.compile(
            root.resolve("examples/museum/gallery.dealui"),
            outputs.resolve("gallery-portable"),
            UiCompiler.Target.PORTABLE
        );
        compiler.build(result, runtimeClasses());
        String generated = Files.readString(result.generatedDirectory().resolve(result.bridgeClass() + ".java"));
        check(!generated.contains("java.awt") && !generated.contains("UiRendererBindings") && !generated.contains("rendererBindings"), "portable bridge has no Swing or AWT dependency");
        try (URLClassLoader loader = new ChildFirstLoader(new java.net.URL[]{result.outputDirectory().resolve("classes").toUri().toURL()}, UiFrameworkTest.class.getClassLoader())) {
            UiPortableBridge bridge = (UiPortableBridge) Class.forName(result.bridgeClass(), true, loader).getConstructor().newInstance();
            check(bridge.componentCapabilities().get("ui.Button").equals("renderer.swing.button"), "portable bridge exposes checked component capabilities without constructing native bindings");
            UiPortableBridge.CheckedMetadata metadata = bridge.checkedMetadata();
            check(metadata.rootStateType().equals("GalleryState") && metadata.reachableInputActions().contains("ToggleDetails") && metadata.usedComponents().contains("ui.Button"), "portable bridge exposes compiler-owned root, action, and component metadata");
            check(metadata.packDigests().values().stream().allMatch(value -> value.matches("[0-9a-f]{64}")), "portable bridge exposes deterministic component-pack digests");
            UiPortableBridge.StateValue state = bridge.initialState();
            UiPortableBridge.StoreValue store = bridge.initialStore();
            UiPortableBridge.Transition initial = bridge.initial(state, store);
            check(texts(initial.tree()).contains("Gallery"), "portable bridge evaluates the same DEAL-owned view tree");
            UiPortableBridge.Node button = nodeWithText(initial.tree(), "Toggle details");
            UiPortableBridge.Prop onClick = button.props().get("onClick");
            UiPortableBridge.Transition changed = bridge.transition(initial.state(), initial.tree(), initial.store(), bridge.action(onClick.actionSlot(), null));
            check(bridge.stateSnapshot(changed.state()).get("expanded").equals(true), "portable component event enters the generated typed DEAL update");
        }
    }

    private static void rowBindings(Path outputs, UiCompiler compiler) throws Exception {
        Path fixture = outputs.resolve("row-bindings"); Files.createDirectories(fixture);
        Files.writeString(fixture.resolve("app.deal"), "export class Row { id: string ; }\nexport class State { rows: Row[] ; chosen: string ; }\nexport class Choose { id: string ; value: string ; }\nexport function initialState(): State { return { rows: [{ id: \"a\" }, { id: \"b\" }] ,chosen: \"\"}; }\n// @ui-update\nexport function choose(state: State, action: Choose): State { return { rows: [], chosen: action.id + action.value }; }\nexport function main(): void { return; }\n");
        Files.writeString(fixture.resolve("pack.dealui-pack"), "export class Props { text: string = \"\"; onChange?: Action; }\nexport component Input(props: Props): View { event onChange(payload: string); capability \"renderer.test.input\"; }\nexport class Children {}\nexport component Column(props: Children): View { children; capability \"renderer.test.column\"; }\n");
        Files.writeString(fixture.resolve("app.dealui"), "import * as app from \"./app\";\nimport * as ui from \"./pack.dealui-pack\";\n// @ui-root\nexport view Rows(state: app.State): View { ui.Column() { ForEach(state.rows, row: app.Row, key: row.id) { ui.Input(text: row.id, onChange: action app.Choose { id: row.id, value: payload }) } } }\n");
        UiCompiler.Result result = compiler.compile(fixture.resolve("app.dealui"), outputs.resolve("row-bindings-output"), UiCompiler.Target.PORTABLE);
        compiler.build(result, runtimeClasses());
        try (URLClassLoader loader = new ChildFirstLoader(new java.net.URL[]{result.outputDirectory().resolve("classes").toUri().toURL()}, UiFrameworkTest.class.getClassLoader())) {
            UiPortableBridge bridge = (UiPortableBridge) Class.forName(result.bridgeClass(), true, loader).getConstructor().newInstance();
            var initial = bridge.initial(bridge.initialState(), bridge.initialStore());
            int a = initial.tree().children().get(0).props().get("onChange").actionSlot();
            int b = initial.tree().children().get(1).props().get("onChange").actionSlot();
            check(a != b, "row instances have distinct bound event handles");
            var changed = bridge.transition(initial.state(), initial.tree(), initial.store(), bridge.action(b, "!"));
            check(bridge.stateSnapshot(changed.state()).get("chosen").equals("b!"), "JVM string event captures correct row identity");
            try { bridge.action(a, "stale"); throw new AssertionError("stale row admitted"); }
            catch (IllegalArgumentException expected) { check(expected.getMessage().contains("stale"), "removed row event rejected"); }
        }
    }

    private static void fractionalKeys(Path outputs, UiCompiler compiler) throws Exception {
        Path fixture = outputs.resolve("fractional-keys"); Files.createDirectories(fixture);
        Files.writeString(fixture.resolve("app.deal"), "export class Row { id: number; }\nexport class State { rows: Row[]; }\nexport function initialState(): State { return {rows: [{id: 1.25}, {id: 1.75}]}; }\nexport function main(): void { return; }\n");
        Files.writeString(fixture.resolve("pack.dealui-pack"), "export class Props { value: number = 0; }\nexport component Text(props: Props): View { capability \"renderer.test.text\"; }\nexport class Children {}\nexport component Column(props: Children): View { children; capability \"renderer.test.column\"; }\n");
        Files.writeString(fixture.resolve("app.dealui"), "import * as app from \"./app\";\nimport * as ui from \"./pack.dealui-pack\";\n// @ui-root\nexport view Rows(state: app.State): View { ui.Column() { ForEach(state.rows, row: app.Row, key: row.id) { ui.Text(value: row.id) } } }\n");
        var result = compiler.compile(fixture.resolve("app.dealui"), outputs.resolve("fractional-keys-output"), UiCompiler.Target.PORTABLE);
        compiler.build(result, runtimeClasses());
        try (URLClassLoader loader = new ChildFirstLoader(new java.net.URL[]{result.outputDirectory().resolve("classes").toUri().toURL()}, UiFrameworkTest.class.getClassLoader())) {
            UiPortableBridge bridge = (UiPortableBridge) Class.forName(result.bridgeClass(), true, loader).getConstructor().newInstance();
            var tree = bridge.initial(bridge.initialState(), bridge.initialStore()).tree();
            check(tree.children().get(0).identity().key().numberValue() == 1.25 && tree.children().get(1).identity().key().numberValue() == 1.75, "fractional number keys preserve distinct portable identities");
        }
    }

    private static void presentationValues(Path outputs, UiCompiler compiler) throws Exception {
        Path fixture=outputs.resolve("presentation-values"); Files.createDirectories(fixture);
        Files.writeString(fixture.resolve("app.deal"), "import * as values from \"ui/values\";\nexport class State { text: string ; }\nexport function initialState(): State { let rejected: string = \"\"; try { values.decimal(1.5); } catch (eUnknown) { let e: Error = eUnknown as Error; rejected = e.name; } return { text: values.decimal(-2147483648) + \"|\" + values.clockMinutes(916) + \"|\" + values.clockMinutes(-1) + \"|\" + values.clockMinutes(1440) + \"|\" + values.decimal(0) + \"|\" + rejected + \"|\" + values.clockMinutes(916.5) }; }\nexport function main(): void { return; }\n");
        Files.writeString(fixture.resolve("pack.dealui-pack"), "export class Props { value: string = \"\"; }\nexport component Text(props: Props): View { capability \"renderer.test.text\"; }\n");
        Files.writeString(fixture.resolve("app.dealui"), "import * as app from \"./app\";\nimport * as ui from \"./pack.dealui-pack\";\n// @ui-root\nexport view Values(state: app.State): View { ui.Text(value: state.text) }\n");
        var result=compiler.compile(fixture.resolve("app.dealui"),outputs.resolve("presentation-values-output"),UiCompiler.Target.PORTABLE); compiler.build(result,runtimeClasses());
        try (URLClassLoader loader = new ChildFirstLoader(new java.net.URL[]{result.outputDirectory().resolve("classes").toUri().toURL()}, UiFrameworkTest.class.getClassLoader())) {
            UiPortableBridge bridge=(UiPortableBridge)Class.forName(result.bridgeClass(),true,loader).getConstructor().newInstance();
            check(bridge.stateSnapshot(bridge.initialState()).get("text").equals("-2147483648|15:16|||0|INVALID_INTEGER|"),"shared presentation primitives execute independently on JVM");
        }
    }

    private static void callbackValueCapture(Path root, Path outputs, UiCompiler compiler) throws Exception {
        Path fixture = outputs.resolve("callback-values");
        Files.createDirectories(fixture);
        Files.copy(root.resolve("src/test/fixtures/js-session/callbacks.deal"), fixture.resolve("callbacks.deal"));
        Files.writeString(fixture.resolve("app.deal"), "import * as callbacks from \"./callbacks\";\nexport class State { value: number; }\nexport function initialState(): State { return {value: callbacks.verify()}; }\nexport function main(): void { return; }\n");
        Files.writeString(fixture.resolve("pack.dealui-pack"), "export class Props { value: number = 0; }\nexport component Number(props: Props): View { capability \"renderer.test.number\"; }\n");
        Files.writeString(fixture.resolve("app.dealui"), "import * as app from \"./app\";\nimport * as ui from \"./pack.dealui-pack\";\n// @ui-root\nexport view Callbacks(state: app.State): View { ui.Number(value: state.value) }\n");
        var result = compiler.compile(fixture.resolve("app.dealui"), outputs.resolve("callback-values-output"), UiCompiler.Target.PORTABLE);
        compiler.build(result, runtimeClasses());
        try (URLClassLoader loader = new ChildFirstLoader(new java.net.URL[]{result.outputDirectory().resolve("classes").toUri().toURL()}, UiFrameworkTest.class.getClassLoader())) {
            UiPortableBridge bridge = (UiPortableBridge) Class.forName(result.bridgeClass(), true, loader).getConstructor().newInstance();
            check(bridge.stateSnapshot(bridge.initialState()).get("value").equals(0.0), "callback adapters retain evaluated values without freezing closure bindings on JVM");
        }
    }

    private static void computedPropLowering(Path outputs, UiCompiler compiler) throws Exception {
        Path fixture = outputs.resolve("computed-props");
        Files.createDirectories(fixture);
        Path logic = fixture.resolve("computed.deal");
        Path pack = fixture.resolve("computed.dealui-pack");
        Path view = fixture.resolve("computed.dealui");
        Files.writeString(logic, "export class State { value: number ; active: boolean ; }\nexport class Update {}\nexport function initialState(): State { return {value: 2, active: true}; }\n// @ui-update\nexport function update(state: State, action: Update): State { return state; }\nexport function main(): void { return; }\n");
        Files.writeString(pack, "export class Props { column: number = 0; visible: boolean = false; scale: number = 1.0; onClick?: Action; }\nexport component Sprite(props: Props): View { event onClick; capability \"renderer.scene.sprite\"; }\n");
        Files.writeString(view, "import * as app from \"./computed\";\nimport * as ui from \"./computed.dealui-pack\";\n// @ui-root\nexport view Computed(state: app.State): View { ui.Sprite(column: state.value - 1, visible: state.active && state.value > 0, scale: 1.0, onClick: action app.Update {}) }\n");
        UiCompiler.Result result = compiler.compile(view, outputs.resolve("computed-props-output"), UiCompiler.Target.PORTABLE);
        compiler.build(result, runtimeClasses());
        String generated = Files.readString(result.outputDirectory().resolve("deal/ui_application.deal"));
        check(generated.contains("numberProp(\"column\", (state.value - 1.0))"), "computed integer props lower with their checked type");
        check(generated.contains("booleanProp(\"visible\", (state.active && (state.value > 0.0)))"), "computed boolean props lower with their checked type");
        Files.writeString(logic, Files.readString(logic).replace("active: boolean ;", "active: boolean ; note?: string;"));
        Files.writeString(view, Files.readString(view).replace("state.active && state.value > 0", "has(state.note)"));
        UiCompiler.Result presence = compiler.compile(view, outputs.resolve("presence-props-output"), UiCompiler.Target.PORTABLE);
        compiler.build(presence, runtimeClasses());
        check(Files.readString(presence.outputDirectory().resolve("deal/ui_application.deal")).contains("Object.hasOwn(state, \"note\")"),
            "view presence lowers to v1.6 Object.hasOwn, not removed DEAL has syntax");
    }

    private static void storageHostCompilation(Path outputs, UiCompiler compiler) throws Exception {
        Path fixture = outputs.resolve("storage-host");
        Files.createDirectories(fixture);
        Path logic = fixture.resolve("storage.deal");
        Path pack = fixture.resolve("storage.dealui-pack");
        Path view = fixture.resolve("storage.dealui");
        Files.writeString(logic, "import * as storage from \"host/storage\";\nexport class State { value: string ; }\nexport class Save {}\nexport class Saved { value: string ; }\nexport class EffectCommand { operation: string ; key: string ; delayMillis: number ; cancellationMode: string ; }\nexport function initialState(): State { return {value: \"ready\"}; }\n// @ui-update\nexport function request(state: State, action: Save): State { return state; }\n// @ui-effect\nexport async function persist(state: State, action: Save): Promise<Saved> { let value: string = await storage.save(\"key\", state.value); return { value: value }; }\n// @ui-update\nexport function complete(state: State, action: Saved): State { return { value: action.value }; }\nexport function main(): void { return; }\n");
        Files.writeString(pack, "export class Props { text: string = \"\"; onClick?: Action; }\nexport component Button(props: Props): View { event onClick; capability \"renderer.swing.button\"; }\n");
        Files.writeString(view, "import * as app from \"./storage\";\nimport * as ui from \"./storage.dealui-pack\";\n// @ui-root\nexport view Storage(state: app.State): View { ui.Button(text: state.value, onClick: action app.Save {}) }\n");
        UiCompiler.Result result = compiler.compile(view, outputs.resolve("storage-host-output"), UiCompiler.Target.PORTABLE);
        compiler.build(result, runtimeClasses());
        String generated = Files.readString(result.generatedDirectory().resolve("Ui_application.java"));
        check(generated.contains("Class.forName(\"HostStorage\")") && generated.contains("__host$host$istorage$save"), "typed host/storage effects compile through the portable Deal UI pipeline");
        check(Files.isRegularFile(result.outputDirectory().resolve("bindings/storage.d.deal")) && Files.readString(result.outputDirectory().resolve("deal.json")).contains("\"host/storage\""), "storage declaration and external binding are staged deterministically");
    }

    private static void compileFrameworkGuide(Path root, Path project) throws Exception {
        String guide = Files.readString(root.resolve("docs/deal-ui-framework-design.md"));
        String view = example(guide, "dealui"), logic = example(guide, "deal"), pack = example(guide, "dealui-pack");
        String api = "export function increment(value: number): Promise<number>;";
        Files.createDirectories(project);
        Path viewFile = project.resolve("counter.dealui"), dealFile = project.resolve("counter.deal");
        var packs = java.util.Map.of("platform/ui", UiParser.parsePack(project.resolve("platform.dealui-pack"), pack));
        var result = UiSourceGenerator.generate(viewFile, view, dealFile, logic, packs, root,
                java.util.Map.of("platform/counter", api));
        Files.writeString(dealFile, UiSourceGenerator.compilerSource(logic) + "\n" + result.augmentation());
        Files.writeString(project.resolve("counter.d.deal"), api);
        Files.writeString(project.resolve("deal.json"), """
                {"languageVersion":"1.6","moduleRoots":["."],
                 "externals":{"platform/counter":{"declaration":"counter.d.deal"}}}
                """);
        Path entry = project.resolve("entry.deal"), diagnostics = project.resolve("diagnostics.json");
        Files.writeString(entry, result.source());
        check(UiTestProject.compile(entry, project.resolve("js"), diagnostics) == 0,
                "Framework guide example compiles: " + diagnostics);
    }

    private static String example(String guide, String language) {
        var block = java.util.regex.Pattern.compile("(?ms)^```" + language + "\\n(.*?)^```$").matcher(guide);
        if (!block.find()) throw new AssertionError("Missing " + language + " example in framework guide");
        return block.group(1);
    }

    private static void compileSemanticExamples(Path root, Path outputs, UiCompiler compiler) throws Exception {
        for (String name : List.of("checkout", "search-mail", "kanban", "dashboard")) {
            UiCompiler.Result result = compiler.compile(root.resolve("examples").resolve(name).resolve(name + ".dealui"), outputs.resolve(name));
            compiler.build(result, runtimeClasses());
            String generated = Files.readString(result.outputDirectory().resolve("deal/ui_application.deal"));
            check(generated.contains("effects.start(") && !generated.contains("function completionActive") && !generated.contains("class NavigationDecision") && !generated.contains("class RequestPolicy") && !generated.contains("class WindowPolicy") && !generated.contains("class OptimisticPolicy") && !generated.contains("class OverlayPolicy"), name + " links shared effect policy without flattening unused interaction declarations");
            exerciseSemanticExample(result, name);
        }
    }

    private static void exerciseSemanticExample(UiCompiler.Result result, String name) throws Exception {
        try (URLClassLoader loader = new ChildFirstLoader(new java.net.URL[]{result.outputDirectory().resolve("classes").toUri().toURL()}, UiFrameworkTest.class.getClassLoader())) {
            UiBridge bridge = Main.bridge(result, loader);
            try (UiProgramRuntime runtime = new UiProgramRuntime(bridge, bridge.title(), bridge.rendererBindings())) {
                switch (name) {
                    case "checkout" -> exerciseCheckout(runtime, bridge);
                    case "search-mail" -> exerciseSearchMail(runtime, bridge);
                    case "kanban" -> exerciseKanban(runtime, bridge);
                    case "dashboard" -> {
                        runtime.renderer().componentForTesting(runtime.tree());
                        check(runtime.renderer().requestedFocusIdForTesting().equals("open-settings"), "dashboard root applies DEAL focus intent");
                        runtime.dispatch(action(runtime.tree(), "Open settings", bridge, null));
                        runtime.awaitIdle();
                        check(runtime.stateSnapshot().get("subscribedScope").equals(1.0), "dashboard overlay opens scoped subscription and focus lifecycle");
                        check(runtime.renderer().modalVisibleForTesting() && !runtime.renderer().underlyingEnabledForTesting(), "dashboard modal uses a blocking Swing layer");
                        check(runtime.renderer().escapeBoundForTesting(), "dashboard modal installs a real Escape InputMap action");
                        JComponent modal = runtime.renderer().modalForTesting();
                        check(modal.getAccessibleContext().getAccessibleRole().equals(javax.accessibility.AccessibleRole.DIALOG) && modal.getAccessibleContext().getAccessibleName().equals("Settings") && modal.getAccessibleContext().getAccessibleDescription().equals("Dashboard settings dialog"), "dashboard modal exposes dialog accessibility metadata");
                        check(runtime.renderer().requestedFocusIdForTesting().equals("settings-name") && runtime.renderer().scopeTimerRunningForTesting(), "dashboard modal applies focus and owns its scoped timer");
                        double activeScope = (Double) runtime.stateSnapshot().get("scopeRevision");
                        runtime.dispatch(action(runtime.tree(), "onScopeTick", bridge, activeScope + 1));
                        runtime.awaitActions();
                        check(runtime.stateSnapshot().get("announcement").equals("Settings dialog opened"), "dashboard rejects stale scoped completion while open");
                        runtime.renderer().fireScopeTimerForTesting();
                        runtime.awaitActions();
                        check(runtime.stateSnapshot().get("announcement").equals("Settings refreshed"), "dashboard accepts matching scoped completion");
                        runtime.renderer().pressEscapeForTesting();
                        runtime.awaitActions();
                        check(!runtime.renderer().modalVisibleForTesting() && runtime.renderer().underlyingEnabledForTesting() && !runtime.renderer().scopeTimerRunningForTesting(), "Escape closes modal and cancels its timer");
                        check(runtime.stateSnapshot().get("command").equals("Escape") && runtime.stateSnapshot().get("scopeRevision").equals(activeScope + 1), "dashboard Escape advances scope and records command semantics");
                        check(runtime.renderer().requestedFocusIdForTesting().equals("open-settings"), "dashboard close restores DEAL focus intent");
                        runtime.dispatch(action(runtime.tree(), "Open settings", bridge, null));
                        runtime.awaitActions();
                        check(runtime.stateSnapshot().get("scopeRevision").equals(activeScope + 2) && runtime.renderer().requestedFocusIdForTesting().equals("settings-name"), "dashboard reopen creates a fresh scope and focus revision");
                        runtime.renderer().close();
                        check(!runtime.renderer().scopeTimerRunningForTesting(), "dashboard host close cancels its scoped timer");
                    }
                    default -> throw new IllegalArgumentException(name);
                }
            }
        }
    }

    private static void exerciseCheckout(UiProgramRuntime runtime, UiBridge bridge) throws Exception {
        JComponent component = runtime.renderer().componentForTesting(runtime.tree());
        JTextField initialEmail = input(component);
        javax.swing.SwingUtilities.invokeAndWait(() -> initialEmail.setText("invalid"));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("dirty").equals(true) && runtime.stateSnapshot().get("touched").equals(false) && runtime.stateSnapshot().get("valid").equals(false), "checkout change marks malformed email dirty without touching it");
        javax.swing.SwingUtilities.invokeAndWait(() -> { for (var listener : initialEmail.getFocusListeners()) listener.focusLost(new java.awt.event.FocusEvent(initialEmail, java.awt.event.FocusEvent.FOCUS_LOST, false)); });
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("touched").equals(true) && texts(runtime.tree()).contains("Enter an email such as name@example.com"), "checkout blur touches and exposes validation");
        runtime.dispatch(action(runtime.tree(), "Continue to payment", bridge, null));
        runtime.awaitIdle();
        check(runtime.stateSnapshot().get("route").equals("checkout/contact") && runtime.stateSnapshot().get("guardMessage").equals("Resolve invalid fields before continuing"), "checkout guard blocks invalid continuation");
        runtime.dispatch(action(runtime.tree(), "Leave checkout", bridge, null));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("leavePending").equals(true) && runtime.stateSnapshot().get("route").equals("checkout/contact"), "checkout requests confirmation for dirty leave");
        runtime.dispatch(action(runtime.tree(), "Stay in checkout", bridge, null));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("leavePending").equals(false), "checkout cancellation retains route");
        JTextField corrected = input(runtime.renderer().componentForTesting(runtime.tree()));
        javax.swing.SwingUtilities.invokeAndWait(() -> corrected.setText("user@example.com"));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("email").equals("user@example.com") && runtime.stateSnapshot().get("valid").equals(true) && runtime.stateSnapshot().get("touched").equals(true), "checkout accepts valid correction without Enter and preserves touched state");
        runtime.dispatch(action(runtime.tree(), "Continue to payment", bridge, null));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("route").equals("checkout/payment"), "checkout permits valid nested navigation");
        runtime.dispatch(action(runtime.tree(), "Back", bridge, null));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("route").equals("checkout/contact"), "checkout back returns from payment to contact");
        runtime.dispatch(action(runtime.tree(), "Back", bridge, null));
        runtime.awaitActions();
        runtime.dispatch(action(runtime.tree(), "Discard and leave", bridge, null));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("route").equals("catalog") && runtime.stateSnapshot().get("leavePending").equals(false), "checkout confirmed dirty leave exits to parent destination");
    }

    private static void exerciseSearchMail(UiProgramRuntime runtime, UiBridge bridge) throws Exception {
        runtime.dispatch(action(runtime.tree(), "onSubmit", bridge, "policy"));
        runtime.awaitActions();
        double firstGeneration = (Double) runtime.stateSnapshot().get("activeGeneration");
        check(runtime.stateSnapshot().get("status").equals("debouncing") && runtime.stateSnapshot().get("searchesStarted").equals(0.0) && texts(runtime.tree()).contains("Waiting to search"), "search exposes debounce before loading or search execution");
        runtime.dispatch(action(runtime.tree(), "onSubmit", bridge, "renderer"));
        runtime.awaitIdle();
        check(runtime.stateSnapshot().get("generation").equals(firstGeneration + 1) && runtime.stateSnapshot().get("activeGeneration").equals(-1.0) && runtime.stateSnapshot().get("searchesStarted").equals(1.0), "search replacement suppresses stale debounce and completes only the active generation");
        check(runtime.stateSnapshot().get("result").equals("1 message matches renderer") && texts(runtime.tree()).containsAll(List.of("Renderer release", "release@deal.dev")) && !texts(runtime.tree()).contains("Portable policy review"), "search matches actual mailbox records");
        runtime.dispatch(action(runtime.tree(), "onSubmit", bridge, "  ReNdErEr  "));
        runtime.awaitIdle();
        check(runtime.stateSnapshot().get("query").equals("renderer") && runtime.stateSnapshot().get("result").equals("1 message matches renderer"), "search normalizes surrounding whitespace and case");
        runtime.dispatch(action(runtime.tree(), "onSubmit", bridge, "policy"));
        runtime.awaitActions();
        double beforeCancel = (Double) runtime.stateSnapshot().get("searchesStarted");
        runtime.dispatch(action(runtime.tree(), "Cancel", bridge, null));
        runtime.awaitIdle();
        check(runtime.stateSnapshot().get("status").equals("cancelled") && runtime.stateSnapshot().get("activeGeneration").equals(-1.0) && runtime.stateSnapshot().get("searchesStarted").equals(beforeCancel), "policy-only Cancel retires keyed debounce before its effect body executes");
        runtime.dispatch(action(runtime.tree(), "onSubmit", bridge, "fail"));
        runtime.awaitIdle();
        check(runtime.stateSnapshot().get("status").equals("error") && runtime.stateSnapshot().get("errorMessage").equals("Local search failed for 'fail'") && texts(runtime.tree()).contains("Local search failed for 'fail'"), "throwing search effect reaches typed error UI");
        double failedGeneration = (Double) runtime.stateSnapshot().get("generation");
        runtime.dispatch(action(runtime.tree(), "Retry", bridge, null));
        runtime.awaitIdle();
        check(runtime.stateSnapshot().get("status").equals("ready") && runtime.stateSnapshot().get("generation").equals(failedGeneration + 1) && runtime.stateSnapshot().get("result").equals("No messages match fail"), "Retry starts a fresh generation with defined successful local retry behavior");
    }

    private static void exerciseKanban(UiProgramRuntime runtime, UiBridge bridge) throws Exception {
        check(texts(runtime.tree()).containsAll(List.of("Ship portable policy", "Review renderer")) && !texts(runtime.tree()).contains("Verify rollback"), "kanban initial window contains exactly the first page");
        runtime.renderer().componentForTesting(runtime.tree());
        check(runtime.renderer().requestedFocusIdForTesting().equals("card-1") && focusIds(runtime.tree()).containsAll(List.of("card-1", "card-2", "card-1-doing", "card-2-done")), "kanban root and per-card controls expose the active focus domain: requested=" + runtime.renderer().requestedFocusIdForTesting() + ", ids=" + focusIds(runtime.tree()));
        JComponent retained = runtime.renderer().componentForTesting(nodeWithFocus(runtime.tree(), "card-2"));
        runtime.dispatch(action(runtime.tree(), "Select Review renderer", bridge, null));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("selectedId").equals(2.0) && runtime.stateSnapshot().get("focusRevision").equals(1.0) && runtime.renderer().requestedFocusIdForTesting().equals("card-2") && texts(runtime.tree()).contains("Selected"), "kanban selects a non-first keyed card and focuses its control");
        check(runtime.renderer().componentForTesting(nodeWithFocus(runtime.tree(), "card-2")) == retained, "kanban selection retains keyed native card-control identity");
        runtime.dispatch(action(runtime.tree(), "Move Review renderer to done", bridge, null));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("revision").equals(1.0) && runtime.stateSnapshot().get("pendingRevision").equals(1.0) && runtime.stateSnapshot().get("focusRevision").equals(2.0), "kanban begins an optimistic revision for the selected non-first card");
        check(cardColumn(runtime.tree(), "Review renderer").equals("done") && runtime.renderer().requestedFocusIdForTesting().equals("card-2-done"), "kanban renders and focuses the selected destination action optimistically");
        runtime.awaitIdle();
        check(runtime.stateSnapshot().get("pendingRevision").equals(0.0) && runtime.stateSnapshot().get("focusRevision").equals(3.0) && runtime.renderer().requestedFocusIdForTesting().equals("card-2") && cardColumn(runtime.tree(), "Review renderer").equals("done"), "kanban commits and returns focus to the selected card");
        runtime.dispatch(action(runtime.tree(), "Next page", bridge, null));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("pageOffset").equals(2.0) && runtime.stateSnapshot().get("focusRevision").equals(4.0) && runtime.renderer().requestedFocusIdForTesting().equals("card-3") && texts(runtime.tree()).containsAll(List.of("Verify rollback", "Publish completion")), "kanban advances to and focuses the next complete window");
        runtime.dispatch(action(runtime.tree(), "Select Verify rollback", bridge, null));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("selectedId").equals(3.0) && runtime.renderer().requestedFocusIdForTesting().equals("card-3"), "kanban selects a card from a later window");
        runtime.dispatch(action(runtime.tree(), "Try denied archive move for Verify rollback", bridge, null));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("pendingRevision").equals(2.0) && cardColumn(runtime.tree(), "Verify rollback").equals("archive") && runtime.renderer().requestedFocusIdForTesting().equals("card-3-archive"), "kanban exposes a denied optimistic move for a later card");
        runtime.awaitIdle();
        check(runtime.stateSnapshot().get("revision").equals(1.0) && runtime.stateSnapshot().get("pendingRevision").equals(0.0) && runtime.stateSnapshot().get("rollbackRevision").equals(1.0) && runtime.stateSnapshot().get("focusRevision").equals(7.0), "kanban rolls back denied destination completion and advances focus revision");
        check(cardColumn(runtime.tree(), "Verify rollback").equals("todo") && runtime.renderer().requestedFocusIdForTesting().equals("card-3"), "kanban rollback restores the later card and its focus");
        runtime.dispatch(action(runtime.tree(), "Next page", bridge, null));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("pageOffset").equals(2.0) && runtime.renderer().requestedFocusIdForTesting().equals("card-3"), "kanban clamps and focuses within the next boundary");
        runtime.dispatch(action(runtime.tree(), "Previous page", bridge, null));
        runtime.awaitActions();
        check(runtime.stateSnapshot().get("pageOffset").equals(0.0) && runtime.renderer().requestedFocusIdForTesting().equals("card-1"), "kanban returns focus to an ID present in the first window");
    }

    private static String cardColumn(UiBridge.Node node, String title) {
        List<String> values = texts(node);
        int index = values.indexOf(title);
        if (index < 0 || index + 1 >= values.size()) throw new IllegalArgumentException("Card not found: " + title);
        return values.get(index + 1);
    }

    private static List<String> focusIds(UiBridge.Node node) {
        List<String> result = new ArrayList<>();
        UiBridge.Prop focus = node.props().get("focusId");
        if (focus != null) result.add(String.valueOf(focus.value()));
        for (UiBridge.Node child : node.children()) result.addAll(focusIds(child));
        return result;
    }

    private static UiBridge.Node nodeWithFocus(UiBridge.Node node, String focusId) {
        UiBridge.Prop focus = node.props().get("focusId");
        if (focus != null && focus.value().equals(focusId)) return node;
        for (UiBridge.Node child : node.children()) {
            try { return nodeWithFocus(child, focusId); } catch (IllegalArgumentException ignored) {}
        }
        throw new IllegalArgumentException("Focus ID not found: " + focusId);
    }

    private static UiBridge.ActionValue action(UiBridge.Node node, String textOrProp, UiBridge bridge, Object payload) {
        UiBridge.Prop direct = node.props().get(textOrProp);
        if (direct != null && direct.actionSlot() >= 0) return bridge.action(direct.actionSlot(), payload);
        UiBridge.Prop text = node.props().get("text");
        if (text != null && text.value().equals(textOrProp)) for (UiBridge.Prop prop : node.props().values()) if (prop.actionSlot() >= 0) { UiBridge.Prop actionPayload = node.props().get("actionPayload"); return bridge.action(prop.actionSlot(), payload == null && actionPayload != null ? actionPayload.value() : payload); }
        for (UiBridge.Node child : node.children()) { try { return action(child, textOrProp, bridge, payload); } catch (IllegalArgumentException ignored) {} }
        throw new IllegalArgumentException("Action not found: " + textOrProp);
    }

    private static void typedPayloadContracts(Path root, Path outputs, UiCompiler compiler) throws Exception {
        Path fixture = outputs.resolve("typed");
        Files.createDirectories(fixture);
        Path logic = fixture.resolve("typed.deal");
        Path pack = fixture.resolve("typed.dealui-pack");
        Path view = fixture.resolve("typed.dealui");
        Files.writeString(logic, "export class State { text: string ; count: number ; amount: number ; flag: boolean ; }\nexport class SetText { value: string ; }\nexport class SetCount { value: number ; }\nexport class SetAmount { value: number ; }\nexport class SetFlag { value: boolean ; }\nexport class Clear {}\nexport class Completed {}\nexport class EffectCommand { operation: string ; key: string ; delayMillis: number ; cancellationMode: string ; }\nexport function initialState(): State { return {text: \"\", count: 0, amount: 0.0, flag: false}; }\n// @ui-update\nexport function setText(state: State, action: SetText): State { return { text: action.value, count: state.count, amount: state.amount, flag: state.flag }; }\n// @ui-update\nexport function setCount(state: State, action: SetCount): State { return { text: state.text, count: action.value, amount: state.amount, flag: state.flag }; }\n// @ui-update\nexport function setAmount(state: State, action: SetAmount): State { return { text: state.text, count: state.count, amount: action.value, flag: state.flag }; }\n// @ui-update\nexport function setFlag(state: State, action: SetFlag): State { return { text: state.text, count: state.count, amount: state.amount, flag: action.value }; }\n// @ui-update\nexport function clear(state: State, action: Clear): State { return {text: \"\", count: 0, amount: 0.0, flag: false}; }\n// @ui-effect-policy\nexport function completePolicy(state: State, action: Clear): EffectCommand { return {operation: \"start\", key: \"typed\", delayMillis: 5, cancellationMode: \"replace\"}; }\n// @ui-effect\nexport async function complete(state: State, action: Clear): Promise<Completed> { return {}; }\n// @ui-effect-failure\nexport function completeFailure(state: State, action: Clear, message: string): Completed { return {}; }\n// @ui-update\nexport function completed(state: State, action: Completed): State { return state; }\nexport function main(): void { return; }\n");
        Files.writeString(pack, "export class Props { onText?: Action; onInt?: Action; onNumber?: Action; onBool?: Action; onClear?: Action; }\nexport component Host(props: Props): View { event onText(payload: string); event onInt(payload: number); event onNumber(payload: number); event onBool(payload: boolean); event onClear; capability \"renderer.swing.card\"; }\n");
        Files.writeString(view, "import * as app from \"./typed\";\nimport * as ui from \"./typed.dealui-pack\";\n// @ui-root\nexport view Typed(state: app.State): View { ui.Host(onText: action app.SetText { value: payload }, onInt: action app.SetCount { value: payload }, onNumber: action app.SetAmount { value: payload }, onBool: action app.SetFlag { value: payload }, onClear: action app.Clear {}) }\n");
        UiCompiler.Result result = compiler.compile(view, outputs.resolve("typed-output"));
        compiler.build(result, runtimeClasses());
        String generated = Files.readString(result.outputDirectory().resolve("deal/ui_application.deal"));
        check(generated.contains("payload: string") && generated.contains("payload: number") && generated.contains("payload: number") && generated.contains("payload: boolean") && generated.contains("function action_4(bindings: Record<string, unknown>): UiAction"), "generated action factories preserve event payload contracts");
        check(generated.contains("function effectCommand") && generated.contains("app.completePolicy") && Files.readString(result.outputDirectory().resolve("deal/framework/ui/effects.deal")).contains("class EffectCommand"), "synchronous DEAL effect policy produces a typed command plan");
        String bridgeSource = Files.readString(result.generatedDirectory().resolve(result.bridgeClass() + ".java"));
        check(bridgeSource.contains("command(call(\"effectCommand\"") && bridgeSource.contains("effectFailure"), "generated bridge exposes typed scheduling and failure completion");
        try (URLClassLoader loader = new ChildFirstLoader(new java.net.URL[]{result.outputDirectory().resolve("classes").toUri().toURL()}, UiFrameworkTest.class.getClassLoader())) {
            UiBridge bridge = Main.bridge(result, loader);
            UiBridge.Node tree = bridge.initial(bridge.initialState(), bridge.initialStore()).tree();
            int textSlot = tree.props().get("onText").actionSlot();
            int intSlot = tree.props().get("onInt").actionSlot();
            int numberSlot = tree.props().get("onNumber").actionSlot();
            int boolSlot = tree.props().get("onBool").actionSlot();
            int clearSlot = tree.props().get("onClear").actionSlot();
            check(bridge.action(textSlot, "text") != null && bridge.action(intSlot, 1.0) != null && bridge.action(numberSlot, 1.5) != null && bridge.action(boolSlot, true) != null && bridge.action(clearSlot, null) != null, "generated bridge accepts exact typed payloads");
            expectPayloadFailure(() -> bridge.action(textSlot, 1L), "string");
            expectPayloadFailure(() -> bridge.action(intSlot, "1"), "number");
            expectPayloadFailure(() -> bridge.action(numberSlot, 1L), "number");
            expectPayloadFailure(() -> bridge.action(boolSlot, "true"), "boolean");
            expectPayloadFailure(() -> bridge.action(clearSlot, ""), "no");
        }
    }

    private static void borrowedHandlerContracts(Path root) throws Exception {
        String original = deal(root);
        String readonlyState = original.replace("  items: Item[] ;", "  readonly items: readonly Item[] ;");
        expectValid(root, source(root), readonlyState, pack(root), "readonly array state binds and iterates without writable projection");
        expect("UI2050", source(root), readonlyState.replace("return {\n    title: state.title,", "state.items[0].title = \"changed\"; return {\n    title: state.title,"));
        String originalUpdate = "export function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState {\n  return {\n    title: state.title,\n    count: state.count,\n    expanded: !state.expanded,\n    items: state.items\n  };\n}";
        expect("UI2050", source(root), original.replace(originalUpdate,
            "export function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { state.expanded = true; return state; }"));
        expect("UI2050", source(root), original.replace(originalUpdate,
            "export function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { state.items[0].title = \"changed\"; return state; }"));
        expect("UI2050", source(root), original.replace(originalUpdate,
            "export function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { let item: Item = state.items[0]; item.title = \"changed\"; return state; }"));
        expect("UI2050", source(root), original.replace("// @ui-update\n" + originalUpdate,
            "function mutate(item: Item): null { item.title = \"changed\"; return null; }\n" +
            "// @ui-update\nexport function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { mutate(state.items[0]); return state; }"));
        expect("UI2050", source(root), original.replace(originalUpdate,
            "export function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { action = action; state.items = state.items; return state; }"));
        expect("UI2050", source(root), original.replace(
            "export function setTitle(state: GalleryState, action: SetTitle): GalleryState {\n  return {\n    title: action.value,\n    count: state.count,\n    expanded: state.expanded,\n    items: state.items\n  };\n}",
            "export function setTitle(state: GalleryState, action: SetTitle): GalleryState { action.value = \"changed\"; return state; }"));

        // A typed Record remains a mutable reference at a borrowed handler boundary.
        String recordHelper = "function mutateLabels(labels: Record<string, string>): void { labels.title = \"changed\"; }\n";
        String recordState = original.replace("  items: Item[] ;", "  items: Item[] ;\n  labels?: Record<string, string>;");
        expect("UI2050", source(root), recordState.replace("// @ui-update\n" + originalUpdate,
            recordHelper + "// @ui-update\nexport function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { mutateLabels(state.labels as Record<string, string>); return state; }"));
        expectValid(root, source(root), original.replace(originalUpdate,
            "export function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { let labels: Record<string, string> = {}; labels.title = state.title; return state; }"), pack(root), "fresh string records remain writable");

        String inspectArrays = original.replace(originalUpdate,
            "export function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { " +
            "let array: boolean = Array.isArray(state.items); return { title: state.title, count: state.count, expanded: array, items: state.items }; }");
        expectValid(root, source(root), inspectArrays, pack(root), "Array.isArray inspects borrowed arrays without escape");
        expectValid(root, source(root), inspectArrays.replace("Array.isArray(state.items)", "Array.isArray(action)"), pack(root), "Array.isArray may inspect a borrowed non-array");
        expectValid(root, source(root), inspectArrays.replace("Array.isArray(state.items)", "Array.isArray(state.items as readonly unknown[])"), pack(root), "Array.isArray preserves readonly borrowed views");
        expectValid(root, source(root), inspectArrays.replace("return { title: state.title", "let flags: boolean[] = [array]; flags[0] = false; return { title: state.title"), pack(root), "Array.isArray returns a fresh scalar, not a borrowed alias");
        expect("UI2050", source(root), inspectArrays.replace("let array: boolean = Array.isArray(state.items);", "let array: boolean = Array.isArray(state.items); state.items[0].title = \"changed\";"));
        expect("UI2050", source(root), inspectArrays.replace("// @ui-update\nexport function toggleDetails", "function inspectAndMutate(items: Item[]): Item[] { items[0].title = \"changed\"; return items; }\n// @ui-update\nexport function toggleDetails").replace("Array.isArray(state.items)", "Array.isArray(inspectAndMutate(state.items))"));

        String freshLocal = original.replace(originalUpdate,
            "export function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { " +
            "let item: Item = { id: 7, title: \"fresh\" }; let items: Item[] = [item]; items[0] = { id: 8, title: \"replacement\" }; " +
            "return { title: state.title, count: state.count, expanded: true, items: items }; }");
        expectValid(root, source(root), freshLocal, pack(root), "fresh local mutation is allowed in UI handlers");
        for (String loop : List.of(
                "while (i < 2) { item.title = \"changed\"; item = state.items[0]; i = i + 1; }",
                "for (let j of [0, 1]) { item.title = \"changed\"; item = state.items[0]; }")) {
            expect("UI2050", source(root), original.replace(originalUpdate,
                    "export function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { "
                    + "let item: Item = { id: 7, title: \"fresh\" }; let i: number = 0; " + loop + " return state; }"));
        }

        String readOnlyHelper = original.replace("// @ui-update\n" + originalUpdate,
            "function titleOf(item: Item): string { return item.title; }\n" +
            "// @ui-update\nexport function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { let title: string = titleOf(state.items[0]); return { title: title, count: state.count, expanded: true, items: state.items }; }");
        expectValid(root, source(root), readOnlyHelper, pack(root), "read-only helpers may consume borrowed values");
        expect("UI2050", source(root), original.replace(originalUpdate,
            "export function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { " +
            "let item: Item = state.items[0] as Item; item.title = \"changed\"; return state; }"));
        expect("UI2050", source(root), original.replace(originalUpdate,
            "export function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { " +
            "for (let item of state.items) { item.title = \"changed\"; } return state; }"));
        expectValid(root, source(root), readOnlyHelper.replace("titleOf(state.items[0])",
            "titleOf(state.items[0] as Item)"), pack(root), "checked assertions preserve read-only borrows");
        String copy = "function copy(s: GalleryState): GalleryState { return { title: s.title, count: s.count, expanded: s.expanded, items: s.items }; }\n";
        String fresh = original.replace("// @ui-update\n" + originalUpdate, copy + "// @ui-update\nexport function toggleDetails(state: GalleryState, action: ToggleDetails): GalleryState { let result: GalleryState = copy(state); result.expanded = true; return result; }");
        expectValid(root, source(root), fresh, pack(root), "fresh helper outer scalar is writable");
        expect("UI2050", source(root), fresh.replace("result.expanded = true;", "result.items[0].title = \"changed\";"));
        expect("UI2050", source(root), fresh.replace(copy, "function copy(s: GalleryState): GalleryState { return s; }\n"));
        expect("UI2050", source(root), fresh.replace(copy, "function copy(s: GalleryState): GalleryState { if (s.expanded) { return s; } return { title: s.title, count: s.count, expanded: false, items: s.items }; }\n"));
        String extracted = fresh.replace(copy, "function copy(s: GalleryState): GalleryState { return { title: s.title, count: s.count, expanded: false, items: s.items }; }\nfunction items(s: GalleryState): Item[] { return s.items; }\n");
        expect("UI2050", source(root), extracted.replace("result.expanded = true;", "let borrowed: Item[] = items(result); borrowed[0].title = \"changed\";"));
        expect("UI1016", source(root).replace("state.title", "app.label(state)"), original);
    }

    private static void previewReachabilityMode(Path root) throws Exception {
        String reducedView = source(root).replace(
            "      ui.Button(\n        text: \"Toggle details\",\n        accessibilityLabel: \"Toggle gallery details\",\n        onClick: action app.ToggleDetails {}\n      )\n",
            "");
        Path directory = Files.createTempDirectory(root.resolve("build"), "preview-");
        Path viewFile = directory.resolve("gallery.dealui");
        Path logicFile = directory.resolve("gallery.deal");
        Path packFile = root.resolve("examples/museum/platform-ui.dealui-pack");
        Files.writeString(viewFile, reducedView.replace("./gallery", logicFile.toString()).replace("./platform-ui.dealui-pack", packFile.toString()));
        Files.writeString(logicFile, deal(root));
        UiChecker checker = new UiChecker();
        UiModel.ViewModule views = UiParser.parseViews(viewFile, Files.readString(viewFile));
        UiModel.DealModule module = checker.parseDeal(logicFile, Files.readString(logicFile));
        UiModel.PackModule parsedPack = UiParser.parsePack(packFile, Files.readString(packFile));
        UiModel.CheckedProgram checked = checker.check(viewFile, views, logicFile, module, java.util.Map.of(packFile.toString(), parsedPack), true);
        check(!checked.metadata().reachableInputActions().contains("ToggleDetails"), "preview mode reports compiler-owned reachable actions without rewriting DEAL");
    }

    private static void typedChildrenContracts(Path root) throws Exception {
        String logic = "export class Item { id: number ; title: string ; }\n" +
            "export class State { items: Item[] ; active: boolean ; }\n" +
            "export class Select { id: number ; }\n" +
            "export function initialState(): State { return {items: [], active: false}; }\n" +
            "// @ui-update\nexport function select(state: State, action: Select): State { return state; }\n" +
            "export function main(): void { return; }\n";
        String uiPack = "export class Empty {}\n" +
            "export class ItemProps { text: string ; onClick?: Action; }\n" +
            "export component NavigationBar(props: Empty): View { children required NavigationItem; capability \"renderer.navigation\"; }\n" +
            "export component NavigationItem(props: ItemProps): View { event onClick; capability \"renderer.navigation.item\"; }\n" +
            "export component Text(props: ItemProps): View { event onClick; capability \"renderer.text\"; }\n";
        String valid = "import * as app from \"./gallery\";\nimport * as ui from \"./platform-ui.dealui-pack\";\n" +
            "// @ui-root\nexport view App(state: app.State): View { ui.NavigationBar() { When(state.active) { ForEach(state.items, item: app.Item, key: item.id) { ui.NavigationItem(text: item.title, onClick: action app.Select { id: item.id }) } } Else { ui.NavigationItem(text: \"Empty\", onClick: action app.Select { id: 0 }) } } }\n";
        expectValid(root, valid, logic, uiPack, "typed children accept direct, conditional, and repeated item components");
        expect("UI2048", valid.replace("ui.NavigationItem(text: item.title", "ui.Text(text: item.title"), logic, uiPack);
        expect("UI2047", valid, logic, uiPack.replace("children required NavigationItem", "children required MissingItem"));

        String graphicsPack = "export class Empty {}\n" +
            "export class ShapeProps { text: string ; onClick?: Action; }\n" +
            "export component Canvas(props: Empty): View { children required Rectangle | Circle; }\n" +
            "export component Rectangle(props: ShapeProps): View { parent required Canvas; event onClick; }\n" +
            "export component Circle(props: ShapeProps): View { parent required Canvas; }\n" +
            "export component Text(props: ShapeProps): View { event onClick; }\n";
        String graphics = "import * as app from \"./gallery\";\nimport * as ui from \"./platform-ui.dealui-pack\";\n" +
            "// @ui-root\nexport view App(state: app.State): View { ui.Canvas() { When(state.active) { ForEach(state.items, item: app.Item, key: item.id) { ui.Rectangle(text: item.title, onClick: action app.Select { id: item.id }) } } Else { ui.Circle(text: \"Empty\") } } }\n";
        expectValid(root, graphics, logic, graphicsPack,
            "typed child unions and required parents pass through When and ForEach");
        expect("UI2048", graphics.replace("ui.Rectangle(text: item.title, onClick: action app.Select { id: item.id })", "ui.Text(text: item.title, onClick: action app.Select { id: item.id })"), logic, graphicsPack);
        String orphan = "import * as app from \"./gallery\";\nimport * as ui from \"./platform-ui.dealui-pack\";\n" +
            "// @ui-root\nexport view App(state: app.State): View { ui.Rectangle(text: \"Orphan\", onClick: action app.Select { id: 0 }) }\n";
        expect("UI2049", orphan, logic, graphicsPack);
    }

    private static void expectValid(Path root, String view, String logic, String uiPack, String message) throws Exception {
        Path directory = Files.createTempDirectory(root.resolve("build"), "valid-");
        Path viewFile = directory.resolve("gallery.dealui");
        Path logicFile = directory.resolve("gallery.deal");
        Path packFile = directory.resolve("platform-ui.dealui-pack");
        Files.writeString(viewFile, view.replace("./gallery", logicFile.toString()).replace("./platform-ui.dealui-pack", packFile.toString()));
        Files.writeString(logicFile, logic);
        Files.writeString(packFile, uiPack);
        UiChecker checker = new UiChecker();
        UiModel.ViewModule views = UiParser.parseViews(viewFile, Files.readString(viewFile));
        UiModel.DealModule module = checker.parseDeal(logicFile, logic);
        UiModel.PackModule parsedPack = UiParser.parsePack(packFile, uiPack);
        checker.check(viewFile, views, logicFile, module, java.util.Map.of(packFile.toString(), parsedPack));
        check(true, message);
    }

    private static void expectPayloadFailure(Runnable operation, String expected) {
        try { operation.run(); throw new AssertionError("Expected " + expected + " payload rejection"); }
        catch (IllegalArgumentException failure) { check(failure.getMessage().contains(expected), expected + " payload rejects coercion"); }
    }

    private static void dependencyStaging(Path root, Path outputs) throws Exception {
        Path fixture = outputs.resolve("dependencies");
        Path framework = fixture.resolve("framework");
        Path application = fixture.resolve("application");
        copyTree(root.resolve("ui"), framework.resolve("ui"));
        Files.createDirectories(framework.resolve("ui/nested"));
        Files.createDirectories(application.resolve("feature"));
        Files.createDirectories(application.resolve("indexed"));
        Files.writeString(application.resolve("indexed/index.deal"),"export function value(): number { return 7; }\n");
        Files.writeString(framework.resolve("ui/shared.deal"), "export class Shared { value: number ; }\n");
        Files.writeString(framework.resolve("ui/nested/policy.deal"), "import * as common from  \"../shared\" ;\nexport function value(): number { let item: common.Shared = {value: 1}; return item.value; }\n");
        Files.writeString(application.resolve("feature/helper.deal"), "import * as sharedAlias from \"../../framework/ui/shared\";\nimport * as policyAlias from \"../../framework/ui/nested/policy.deal\";\nexport function helper(): number { return policyAlias.value() + 1; }\n");
        String logic = "import * as directory from \"./indexed\";\nimport * as helperAlias from \"./feature/helper\" ;\nimport * as duplicateAlias from \"../framework/ui/./shared\";\n// from \"../framework/ui/shared\"\nexport class State { value: number ; shared: duplicateAlias.Shared; }\nexport function untouched(): string { return \"from \\\"../framework/ui/shared\\\"\".trim(); }\nexport function initialState(): State { return {value: directory.value(), shared: {value: 3}}; }\nexport function main(): void { return; }\n";
        Files.writeString(application.resolve("app.deal"), logic);
        Files.writeString(application.resolve("pack.dealui-pack"), "export class TextProps { value: string = \"\"; }\nexport component Text(props: TextProps): View { capability \"renderer.swing.text\"; }\n");
        Files.writeString(application.resolve("app.dealui"), "import * as app from \"./app\";\nimport * as ui from \"./pack.dealui-pack\";\n// @ui-root\nexport view App(state: app.State): View { ui.Text(value: \"ok\") }\n");
        UiCompiler compiler = new UiCompiler(fsRoot(), framework);
        UiCompiler.Result result = compiler.compile(application.resolve("app.dealui"), outputs.resolve("dependencies-output"));
        Path staged = result.outputDirectory().resolve("deal");
        String stagedApp = Files.readString(staged.resolve("application/app.deal"));
        String stagedHelper = Files.readString(staged.resolve("application/feature/helper.deal"));
        check(stagedApp.contains("import * as helperAlias from \"./feature/helper\" ;") && stagedApp.contains("import * as duplicateAlias from \"../framework/ui/shared\";"), "cross-root imports use stable logical prefixes");
        check(stagedApp.contains("\"from \\\"../framework/ui/shared\\\"\".trim()") && stagedApp.contains("// from \"../framework/ui/shared\""), "unrelated strings and comments are preserved");
        check(stagedHelper.contains("from \"../../framework/ui/nested/policy\"") && Files.isRegularFile(staged.resolve("framework/ui/nested/policy.deal")), "transitive dependencies preserve approved-root layout");
        check(Files.readString(staged.resolve("framework/ui/nested/policy.deal")).contains("from  \"../shared\""), "transitive import token formatting is preserved");
        String entry=Files.readString(staged.resolve("ui_application.deal"));
        check(entry.contains("from \"./application/app\""), "generated application import uses the logical application prefix");
        check(entry.contains("from \"./framework/ui/core\"")&& !entry.contains("export class ViewNode"),"framework remains ordinary linked modules");
        check(stagedApp.contains("from \"./indexed/index\"")&&Files.isRegularFile(staged.resolve("application/indexed/index.deal")),"core directory import resolution stages selected provider");
        try (var files = Files.walk(staged)) { check(files.filter(path -> path.getFileName().toString().equals("shared.deal")).count() == 1, "canonical dependency paths are deduplicated"); }
        try (var files = Files.walk(staged)) { check(files.map(staged::relativize).noneMatch(path -> path.toString().contains(root.toString()) || path.toString().contains(fsRoot().toString())), "staged paths contain no absolute host path segments"); }
        UiCompiler.Result repeated = compiler.compile(application.resolve("app.dealui"), outputs.resolve("dependencies-output-repeat"));
        check(stagedSnapshot(staged).equals(stagedSnapshot(repeated.outputDirectory().resolve("deal"))), "staged output paths and contents are stable across output directories");
        Path outside = outputs.resolve("outside.deal");
        Files.writeString(outside, "export function value(): number { return 1; }\n");
        Path escape = application.resolve("escape.deal");
        Files.writeString(escape, "import * as outside from \"../../outside\";\nexport class State { value: number ; }\nexport function initialState(): State { return {value: 0}; }\nexport function main(): void { return; }\n");
        Files.writeString(application.resolve("escape.dealui"), "import * as app from \"./escape\";\nimport * as ui from \"./pack.dealui-pack\";\n// @ui-root\nexport view Escape(state: app.State): View { ui.Text(value: \"escape\") }\n");
        expectDependencyEscape(compiler, application.resolve("escape.dealui"), outputs.resolve("escape-output"), "'../../outside' imported by application/escape.deal");
        Path link = application.resolve("linked.deal");
        try {
            Files.createSymbolicLink(link, outside);
            Path symlink = application.resolve("symlink.deal");
            Files.writeString(symlink, "import * as linked from \"./linked\";\nexport class State { value: number ; }\nexport function initialState(): State { return {value: 0}; }\nexport function main(): void { return; }\n");
            Files.writeString(application.resolve("symlink.dealui"), "import * as app from \"./symlink\";\nimport * as ui from \"./pack.dealui-pack\";\n// @ui-root\nexport view Symlink(state: app.State): View { ui.Text(value: \"symlink\") }\n");
            expectDependencyEscape(compiler, application.resolve("symlink.dealui"), outputs.resolve("symlink-output"), "'./linked' imported by application/symlink.deal");
        } catch (UnsupportedOperationException | java.nio.file.FileSystemException ignored) {}
        Path missing = application.resolve("missing.deal");
        Files.writeString(missing, "import * as absent from \"./absent\";\nexport class State { value: number ; }\nexport function initialState(): State { return {value: 0}; }\nexport function main(): void { return; }\n");
        Files.writeString(application.resolve("missing.dealui"), "import * as app from \"./missing\";\nimport * as ui from \"./pack.dealui-pack\";\n// @ui-root\nexport view Missing(state: app.State): View { ui.Text(value: \"missing\") }\n");
        try { compiler.compile(application.resolve("missing.dealui"), outputs.resolve("missing-output")); throw new AssertionError("Expected missing dependency failure"); }
        catch (UiDiagnostic failure) { check(failure.code().equals("E2003") && failure.getMessage().contains("./absent") && failure.file().toString().contains("missing.deal"), "core missing dependency diagnostics retain importer and specifier"); }
        expectInvalidImport(compiler, application, outputs, "std/../console", "Unsupported bare DEAL dependency 'std/../console'");
        expectInvalidImport(compiler, application, outputs, "std/coroutine", "Unsupported bare DEAL dependency 'std/coroutine'");
        expectInvalidImport(compiler, application, outputs, "std/string/", "Unsupported bare DEAL dependency 'std/string/'");
        expectInvalidImport(compiler, application, outputs, "host/mail", "Unsupported bare DEAL dependency 'host/mail'");
        expectInvalidImport(compiler, application, outputs, "std/string", "Unsupported bare DEAL dependency 'std/string'");
    }

    private static void expectInvalidImport(UiCompiler compiler, Path application, Path outputs, String specifier, String expected) throws Exception {
        String name = "invalid-import-" + Integer.toUnsignedString(specifier.hashCode());
        Path logic = application.resolve(name + ".deal");
        Files.writeString(logic, "import * as dependency from \"" + specifier + "\";\nexport class State { value: number ; }\nexport function initialState(): State { return {value: 0}; }\nexport function main(): void { return; }\n");
        Path view = application.resolve(name + ".dealui");
        Files.writeString(view, "import * as app from \"./" + name + "\";\nimport * as ui from \"./pack.dealui-pack\";\n// @ui-root\nexport view Invalid(state: app.State): View { ui.Text(value: \"invalid\") }\n");
        try { compiler.compile(view, outputs.resolve(name)); throw new AssertionError("Expected invalid import failure"); }
        catch (UiDiagnostic failure) { check(failure.code().equals("E2003") && failure.getMessage().contains(specifier) && failure.file().toString().contains(name + ".deal"), "core missing bare imports report importer and specifier"); }
    }

    private static void expectDependencyEscape(UiCompiler compiler, Path view, Path output, String detail) throws Exception {
        try { compiler.compile(view, output); throw new AssertionError("Expected dependency escape failure"); }
        catch (java.io.IOException failure) { check(failure.getMessage().equals("DEAL dependency escape rejected: " + detail), "dependency escapes report deterministic logical diagnostics"); }
    }

    private static java.util.Map<String, String> stagedSnapshot(Path root) throws Exception {
        java.util.Map<String, String> snapshot = new java.util.TreeMap<>();
        try (var files = Files.walk(root)) { for (Path file : files.filter(Files::isRegularFile).toList()) snapshot.put(root.relativize(file).toString().replace(java.io.File.separatorChar, '/'), Files.readString(file)); }
        return snapshot;
    }

    private static void expect(String code, String view) throws Exception { expect(code, view, deal(Path.of("").toAbsolutePath())); }
    private static void expect(String code, String view, String logic) throws Exception {
        expect(code, view, logic, pack(Path.of("").toAbsolutePath()));
    }
    private static void expect(String code, String view, String logic, String uiPack) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        Path directory = Files.createTempDirectory(root.resolve("build"), "invalid-");
        Files.writeString(directory.resolve("gallery.dealui"), view.replace("./gallery", directory.resolve("gallery").toString()).replace("./platform-ui.dealui-pack", root.resolve("examples/museum/platform-ui.dealui-pack").toString()));
        Files.writeString(directory.resolve("gallery.deal"), logic);
        try {
            UiModel.ViewModule views = UiParser.parseViews(directory.resolve("gallery.dealui"), Files.readString(directory.resolve("gallery.dealui")));
            UiChecker checker = new UiChecker();
            UiModel.DealModule module = checker.parseDeal(directory.resolve("gallery.deal"), logic);
            UiModel.PackModule pack = UiParser.parsePack(root.resolve("examples/museum/platform-ui.dealui-pack"), uiPack);
            checker.check(directory.resolve("gallery.dealui"), views, directory.resolve("gallery.deal"), module, java.util.Map.of(root.resolve("examples/museum/platform-ui.dealui-pack").toString(), pack));
            throw new AssertionError("Expected " + code);
        } catch (UiDiagnostic diagnostic) { check(diagnostic.code().equals(code), code + " is reported"); }
    }
    private static void expectPack(String code, String pack) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        UiModel.ViewModule views = UiParser.parseViews(root.resolve("examples/museum/gallery.dealui"), source(root));
        UiChecker checker = new UiChecker();
        UiModel.DealModule deal = checker.parseDeal(root.resolve("examples/museum/gallery.deal"), deal(root));
        try {
            checker.check(root.resolve("examples/museum/gallery.dealui"), views, root.resolve("examples/museum/gallery.deal"), deal, java.util.Map.of("./platform-ui.dealui-pack", UiParser.parsePack(root.resolve("examples/museum/platform-ui.dealui-pack"), pack)));
            throw new AssertionError("Expected " + code);
        } catch (UiDiagnostic diagnostic) { check(diagnostic.code().equals(code), code + " is reported"); }
    }

    private static String source(Path root) throws Exception { return Files.readString(root.resolve("examples/museum/gallery.dealui")); }
    private static String deal(Path root) throws Exception { return Files.readString(root.resolve("examples/museum/gallery.deal")); }
    private static String pack(Path root) throws Exception { return Files.readString(root.resolve("examples/museum/platform-ui.dealui-pack")); }
    private static List<String> texts(UiBridge.Node node) { List<String> values = new ArrayList<>(); collect(node, values); return values; }
    private static void collect(UiBridge.Node node, List<String> values) { UiBridge.Prop prop = node.props().get("value"); if (prop != null) values.add(prop.value() instanceof Number n ? java.math.BigDecimal.valueOf(n.doubleValue()).stripTrailingZeros().toPlainString() : String.valueOf(prop.value())); node.children().forEach(child -> collect(child, values)); }
    private static UiPortableBridge.Node nodeWithText(UiPortableBridge.Node node, String text) {
        UiPortableBridge.Prop value = node.props().get("text");
        if (value != null && value.value().equals(text)) return node;
        for (UiPortableBridge.Node child : node.children()) {
            UiPortableBridge.Node found = nodeWithText(child, text);
            if (found != null) return found;
        }
        return null;
    }
    private static AbstractButton button(Component component, String text) { if (component instanceof AbstractButton value && value.getText().equals(text)) return value; if (component instanceof Container container) for (Component child : container.getComponents()) { AbstractButton found = button(child, text); if (found != null) return found; } return null; }
    private static JTextField input(Component component) { if (component instanceof JTextField value) return value; if (component instanceof Container container) for (Component child : container.getComponents()) { JTextField found = input(child); if (found != null) return found; } return null; }
    private static JComponent named(Component component, String name, String text) { if (component instanceof JLabel label && label.getName().equals(name) && label.getText().equals(text)) return label; if (component instanceof Container container) for (Component child : container.getComponents()) { JComponent found = named(child, name, text); if (found != null) return found; } return null; }
    private static Path runtimeClasses() throws Exception { return Path.of(UiBridge.class.getProtectionDomain().getCodeSource().getLocation().toURI()); }
    /**
     * The core checkout this suite compiles with: the suite's declared root
     * first, then the caller's environment, then the sibling convention. A
     * missing checkout is named as such instead of failing later as an
     * unbuilt compiler.
     */
    private static Path fsRoot() {
        String declared = System.getProperty("deal.home");
        Path root = declared != null && !declared.isEmpty() ? Path.of(declared)
            : System.getenv("DEAL_FS_ROOT") != null ? Path.of(System.getenv("DEAL_FS_ROOT"))
            : Path.of("../deal");
        if (!java.nio.file.Files.isDirectory(root)) {
            throw new AssertionError("UiFrameworkTest: the core checkout is not configured ("
                + root.toAbsolutePath() + " is absent); pass -Ddeal.home=<core checkout>");
        }
        return root;
    }
    private static void copyTree(Path source, Path target) throws Exception { try (var files = Files.walk(source)) { for (Path file : files.toList()) { Path destination = target.resolve(source.relativize(file)); if (Files.isDirectory(file)) Files.createDirectories(destination); else Files.copy(file, destination); } } }
    private static void recreate(Path path) throws Exception { if (Files.exists(path)) try (var files = Files.walk(path)) { for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(file); } Files.createDirectories(path); }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); passed++; }

    private static final class ChildFirstLoader extends URLClassLoader {
        private ChildFirstLoader(java.net.URL[] urls, ClassLoader parent) { super(urls, parent); }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("deal.") && !name.startsWith("deal.codegen.jvm.JvmRuntime") && !name.startsWith("deal.codegen.jvm.JvmJson")) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) try { loaded = findClass(name); } catch (ClassNotFoundException ignored) { loaded = super.loadClass(name, false); }
                if (resolve) resolveClass(loaded);
                return loaded;
            }
        }
    }
}
