package deal.ui;

import deal.amend.CompilerProtocol;

import java.util.List;
import java.util.Map;

/** Compiler-owned UI identities and atomic edit protocol tests. */
public final class UiCompilerWorkspaceTest {
    private static final String PACK = """
            pack version "test-v1";
            export class ColumnProps { onClick?: Action; }
            export class TextProps { value: string; tone?: string; }
            export class ButtonProps { text: string; onClick?: Action; }
            export component Column(props: ColumnProps): View { children optional; event onClick; }
            export component Text(props: TextProps): View;
            export component Button(props: ButtonProps): View { event onClick; accessibility text; }
            """;
    private static final String DEAL = """
            export class AppState { title: string ; count: number ; }
            export class IncrementAction {}
            export function initialState(): AppState { return {title: "Ready", count: 0}; }
            // @ui-update
            export function update(state: AppState, action: IncrementAction): AppState {
              return {title: state.title, count: state.count + 1};
            }
            """;
    private static final String UI = """
            import * as app from "./app.deal";
            import * as ui from "./ui.pack";
            // @ui-root
            export view App(state: app.AppState): View {
              ui.Column(onClick: action app.IncrementAction {}) {
                ui.Text(value: state.title)
                ui.Button(text: "Add", onClick: action app.IncrementAction {})
              }
            }
            """;

    private UiCompilerWorkspaceTest() {}

    private static void quotedSyntaxRemainsLiteralText() {
        for (String text : List.of("-", "+", "!", "null", "true", "false", "action", "has", "(", ")", "{", "}", "[", "]", ",", ":", "When", "ForEach")) {
            String source = UI.replace("\"Add\"", "\"" + text + "\"");
            var parsed = UiParser.parseViews(java.nio.file.Path.of("app.dealui"), source);
            var column = (UiModel.Call) parsed.views().getFirst().nodes().getFirst();
            var button = (UiModel.Call) column.children().getLast();
            check(button.arguments().get("text") instanceof UiModel.Literal literal
                    && literal.type().equals("string") && text.equals(literal.value()),
                    "quoted syntax must remain a string literal: " + text);
            check(CanonicalCompiler.inspectCanonicalApp(DEAL, source, PACK, "./ui.pack").valid(),
                    "quoted label must compile through the canonical checker: " + text);
        }
    }

    public static void main(String[] args) {
        compilerDiagnosticEvidenceSurvivesUiWrapping();
        uiDiagnosticsUseV3Snapshots();
        readonlyTypeAnnotationsRoundtrip();
        quotedSyntaxRemainsLiteralText();
        hostReadinessUsesPackAndActionTypes();
        capabilityTransactionsAndSchema();
        diagnosticEvidenceUsesRejectedUiAndRealFile();
        stateProducerQueriesUseTypedBodies();
        eventContractsIncludeNestedPayloadTypes();
        identitiesAreDeterministicAndCommentIndependent();
        subtreeRepairIsAtomicAndScoped();
        propertyEditPreservesSiblings();
        typeMismatchPublishesExpectedAndActualTypes();
        absentDeclaredPropertyCanBeInserted();
        childInsertionUsesTheActualChildBlock();
        parserGeometryIgnoresQuotedAndCommentDelimiters();
        elseWhenEditsUseAuthoredSpans();
        staleNodeCannotModifyNewRevision();
        canonicalFacadeBlocksCrossArtifactMismatch();
        initializerMustMatchTheGeneratedBridge();
        handlerMarkersBelongToOuterDeclarations();
        effectPoliciesMustProveTheyCannotStartWithoutAnEffect();
        ancestorSubtreeCanRepairDescendantInterfaceErrors();
        canonicalDealChangeRequiresAnnotatedUpdateHandlers();
        declaredHostCapabilityRequiresPackComponent();
        unreachableActionDiagnosticIsComplete();
        frameworkDiagnosticsUseCompilerOwnedRepairSlots();
        borrowedMutationDiagnosticOwnsHandlerSlot();
        semanticQueryScopesUiOperations();
        checkedUiChangesRequireQueriedFingerprint();
        documentQueryAddsAndRemovesViewsAtomically();
        inspectChangeBuildsUiDependencyCone();
        editSurfaceContainsOnlyCompilerOwnedVisualContext();
        editSurfaceCarriesForEachLexicalTypes();
        repairWorkspacePatchesOnlyRejectedUiSlot();
        repairCanAllocateNewUiNodeSlot();
        System.out.println("UiCompilerWorkspaceTest: all tests passed");
    }

    private static void compilerDiagnosticEvidenceSurvivesUiWrapping() {
        var lexed = new deal.lexer.Lexer("export function broken(): void { const x = ; }", "candidate.deal").tokenize();
        var parsed = new deal.parser.Parser(lexed.tokens(), "candidate.deal").parse();
        var producer = parsed.diagnostics().getFirst();
        var wrapped = new UiDiagnostic(producer).withRepairArtifact("deal");
        check(wrapped.compilerDiagnostic() == producer, "UI wrapper preserves the exact compiler diagnostic");
        check(wrapped.expected().equals(producer.facts().expected())
                && wrapped.actual().equals(producer.facts().actual()), "typed facts survive UI wrapping");
        check(wrapped.endColumn() + 1 == producer.range().endColumn(), "inclusive UI coordinates project half-open compiler ranges");
        check(deal.diagnostics.DiagnosticStructuredOutput.toJson(List.of(wrapped.compilerDiagnostic()))
                .equals(deal.diagnostics.DiagnosticStructuredOutput.toJson(List.of(producer))),
                "range, facts, notes and occurrence serialization is unchanged");
    }

    private static void readonlyTypeAnnotationsRoundtrip() {
        for (String value : List.of("string", "unknown")) {
            var type = new UiModel.TypeRef("Record<string, " + value + ">", false, 1, List.of(true));
            var parsed = UiParser.parseViews(java.nio.file.Path.of("records.dealui"),
                "export view Records(values: " + type.sourceType(type.name()) + "): View {}");
            check(parsed.views().getFirst().parameters().getFirst().type().equals(type), "closed Record annotations preserve readonly layers");
        }
        try {
            UiParser.parseViews(java.nio.file.Path.of("records.dealui"), "export view Records(values: Record<string, number>): View {}");
            throw new AssertionError("No general Record applications");
        } catch (UiDiagnostic expected) { check(expected.code().equals("UI1007"), "unsupported Record value type rejects"); }
        for (var layers : List.of(List.of(true, false), List.of(false, true), List.of(true, true))) {
            var type = new UiModel.TypeRef("app.Row", false, 2, layers);
            var parsed = UiParser.parseViews(java.nio.file.Path.of("arrays.dealui"),
                    "export view Arrays(values: " + type.sourceType(type.name()) + "): View {}");
            check(parsed.views().getFirst().parameters().getFirst().type().equals(type), "preserve each readonly array layer");
        }
        var nullableElement = UiParser.parseViews(java.nio.file.Path.of("arrays.dealui"),
                "export view Arrays(values: (number | null)[]): View {}").views().getFirst().parameters().getFirst().type();
        check(!nullableElement.optional() && nullableElement.elementType().optional(), "element nullability stays inside the array");
        check(nullableElement.sourceType(nullableElement.name()).equals("(number | null)[]"), "nullable elements print faithfully");
    }

    private static void uiDiagnosticsUseV3Snapshots() {
        var path = java.nio.file.Path.of("/candidate/view.dealui");
        String source = "export view Broken(): View {}";
        var diagnostic = new UiDiagnostic("UI2037", "View requires one root", path, 1, 1);
        String json = diagnostic.toJson(path.getParent(), java.util.Map.of(path.toString(), source));
        check(json.contains("\"version\":3") && json.contains("\"status\":\"rejected\""), "UI diagnostics use compiler v3");
        check(json.contains("\"file\":\"view.dealui\"") && json.contains("\"file\":0"), "UI ranges reference shared root-relative file snapshots");
        check(json.contains("\"responsibility\":\"SOURCE_CONTRACT\"") && json.contains("\"revision\":"), "UI producer owns source responsibility and revision");
        check(!json.contains("classification") && !json.contains("compilation"), "no obsolete diagnostic envelope");
    }

    private static void diagnosticEvidenceUsesRejectedUiAndRealFile() {
        String tokenPack = PACK.replace("export class ColumnProps {", "export class ColumnProps { spacing?: Space;")
                .replace("children optional; event onClick;", "children optional; event onClick; token spacing;")
                + "\nexport class Space { value: number; }\nexport token spaceMd: Space = { value: 16 };\n";
        var tokenDiagnostic = CanonicalCompiler.inspectCanonicalApp(DEAL,
                UI.replace("ui.Column(onClick:", "ui.Column(spacing: \"spaceMd\", onClick:"), tokenPack, "./ui.pack")
                .diagnostics().stream().filter(d -> d.code().equals("UI2013")).findFirst().orElseThrow();
        check(tokenDiagnostic.message().contains("ui.Column.spacing") && tokenDiagnostic.message().contains("ui.spaceMd")
                && tokenDiagnostic.message().contains("not quoted text"), "token diagnostic must identify property and valid references");
        try {
            UiParser.parseViews(java.nio.file.Path.of("action.dealui"),
                    "export view App(state: app.State): View { ui.Button(onClick: action app.Select(id: 1) { }) }");
            throw new AssertionError("action call syntax must fail");
        } catch (UiDiagnostic failure) {
            check(failure.code().equals("UI1009") && failure.actual().equals("(")
                            && failure.expected().contains("action app.Select { field: value }")
                            && failure.getMessage().contains("not function-call arguments"),
                    "action initializer diagnostic must explain the grammar production being repaired");
        }
        String badUi = UI.replace("value: state.title", "value: state.title state.count");
        var diagnostic = CanonicalCompiler.inspectCanonicalApp(DEAL, badUi, PACK, "./ui.pack")
                .diagnostics().stream().filter(value -> value.code().equals("UI1009")).findFirst().orElseThrow();
        check(diagnostic.contextRequest() != null
                        && !diagnostic.contextRequest().revision().sourceDigest().isEmpty(),
                "UI inspection publishes revision-pinned context evidence");
        check(diagnostic.expected().equals(")") && diagnostic.actual().equals("state"),
                "UI parser must identify expected and actual tokens");
        check(diagnostic.range().endColumn() > diagnostic.range().startColumn(), "token range must not collapse to a point");
        try {
            UiParser.parseViews(java.nio.file.Path.of("actual.dealui"), "/* unfinished");
            throw new AssertionError("unfinished comment must fail");
        } catch (UiDiagnostic failure) {
            check(failure.file().toString().equals("actual.dealui"), "lexer diagnostics must preserve the caller file");
        }
    }

    private static void stateProducerQueriesUseTypedBodies() {
        String source = DEAL + "\nfunction cloneState(state: AppState): AppState { return state; }\n"
                + "function unrelated(): number { return 3; }\n";
        var producers = CanonicalCompiler.queryRootStateProducers(source);
        check(producers.size() == 2, "state producers include helpers but exclude initializer and scalar functions");
        check(producers.stream().allMatch(slice -> slice.allowedOperations().stream()
                .anyMatch(operation -> operation.operation().equals("replaceFunctionBody"))),
                "each producer must carry its compiler-issued body edit operation");
        check(producers.equals(CanonicalCompiler.queryRootStateProducers(source)), "producer inspection is deterministic");
    }

    private static void eventContractsIncludeNestedPayloadTypes() {
        String pack = PACK + """
                export class Position { x: number ; y: number ; }
                export class Gesture { position: Position; phase: number ; }
                export class GestureProps { onChange?: Action; }
                export component GestureArea(props: GestureProps): View { event onChange(payload: Gesture); }
                """;
        var inspection = CanonicalCompiler.inspectCanonicalApp(DEAL, UI, pack, "./ui.pack");
        var event = inspection.componentPack().components().stream()
                .filter(component -> component.name().equals("GestureArea")).findFirst().orElseThrow().events().get(0);
        check(event.bindingRoot().equals("payload"), "event root is compiler-owned");
        check(event.payloadTypes().size() == 2, "nested payload records must be included");
        check(event.payloadTypes().get(1).fields().get(0).type().equals("number"), "payload field types survive metadata");
    }

    private static void editSurfaceContainsOnlyCompilerOwnedVisualContext() {
        String pack = """
                pack version "edit-v1";
                export class ThemeProps { primary: string; }
                export class ColumnProps {}
                export class TextProps { value: string; }
                export class ButtonProps { text: string; onClick?: Action; }
                export component AppTheme(props: ThemeProps): View { children required; }
                export component Column(props: ColumnProps): View { children optional; }
                export component Text(props: TextProps): View;
                export component Button(props: ButtonProps): View { event onClick; }
                """;
        String ui = """
                import * as app from "./app.deal";
                import * as ui from "./ui.pack";
                // @ui-root
                export view App(state: app.AppState): View {
                  ui.AppTheme(primary: "#336699") {
                    ui.Column() {
                      ui.Text(value: state.title)
                      ui.Button(text: "Add", onClick: action app.IncrementAction {})
                    }
                  }
                }
                """;
        var inspection = UiCompilerWorkspace.inspect(DEAL, ui, pack, "./ui.pack");
        var text = inspection.nodes().stream()
                .filter(value -> value.component().equals("ui.Text")).findFirst().orElseThrow();
        var surface = UiCompilerWorkspace.queryEditSurface(
                DEAL, ui, pack, "./ui.pack", text.id());
        check(surface.source().equals("ui.Text(value: state.title)"),
                "edit surface must contain only the selected subtree source: " + surface.source());
        check(surface.parent() != null && surface.parent().component().equals("ui.Column"),
                "edit surface must include the immediate parent contract anchor");
        check(surface.statePaths().equals(List.of("state.title")),
                "edit surface must include recursive state dependencies only");
        check(surface.compatibleActions().isEmpty(), "a text node must not receive unrelated actions");
        check(surface.lexicalBindings().stream().anyMatch(value -> value.name().equals("state")), "root binding is typed");
        check(surface.bindingTypes().stream().anyMatch(value -> value.name().equals("AppState")), "root type fields are available");
        check(surface.appThemeSource().contains("#336699") && !surface.appThemeSource().contains("ui.Text"),
                "edit surface must include the theme without leaking the full view");
        check(surface.componentContracts().stream().map(UiCompilerWorkspace.UiComponentContract::name)
                        .collect(java.util.stream.Collectors.toSet()).equals(java.util.Set.of("Column", "Text")),
                "edit surface must include only target and parent component contracts");
        check(surface.allowedOperation().operation().equals(UiCompilerWorkspace.REPLACE_SUBTREE)
                        && surface.allowedOperation().targetId().equals(text.id()),
                "edit surface must grant only replacement of the selected subtree");
    }

    private static void inspectChangeBuildsUiDependencyCone() {
        var inspection = UiCompilerWorkspace.inspect(DEAL, UI, PACK, "./ui.pack");
        var text = inspection.nodes().stream()
                .filter(value -> value.component().equals("ui.Text")).findFirst().orElseThrow();
        var change = UiCompilerWorkspace.inspectChange(
                DEAL, UI, PACK, "./ui.pack", inspection.sourceDigest(), List.of(text.id()),
                List.of(UiCompilerWorkspace.REPLACE_SUBTREE));
        check(change.diagnostics().isEmpty(), "current UI node must be inspectable");
    }

    private static void editSurfaceCarriesForEachLexicalTypes() {
        String deal = "export class Item { id: number ; title: string ; }\n"
                + "export class AppState { items: Item[] ; }\n"
                + "export function initialState(): AppState { return {items: []}; }";
        String ui = """
                import * as app from "./app.deal";
                import * as ui from "./ui.pack";
                // @ui-root
                export view App(state: app.AppState): View {
                  ui.Column() {
                    ForEach(state.items, item: app.Item, key: item.id) {
                      ui.Column() { ui.Text(value: item.title) }
                    }
                  }
                }
                """;
        var inspection = UiCompilerWorkspace.inspect(deal, ui, PACK, "./ui.pack");
        var node = inspection.nodes().stream().filter(value -> value.component().equals("ui.Text")).findFirst().orElseThrow();
        var surface = UiCompilerWorkspace.queryEditSurface(deal, ui, PACK, "./ui.pack", node.id());
        check(surface.lexicalBindings().stream().anyMatch(value -> value.name().equals("item") && value.type().name().equals("app.Item")),
                "nested subtree inherits the ForEach variable even when its immediate parent is a Column");
        check(surface.bindingTypes().stream().anyMatch(value -> value.name().equals("Item")
                        && value.fields().stream().anyMatch(field -> field.name().equals("title") && field.type().equals("string"))),
                "the lexical item record exposes checked field types");
        check(surface.source().equals("ui.Text(value: item.title)"), "context lookup must not expand the source subtree");
    }

    private static void repairWorkspacePatchesOnlyRejectedUiSlot() {
        var inspection = UiCompilerWorkspace.inspect(DEAL, UI, PACK, "./ui.pack");
        var text = inspection.nodes().stream()
                .filter(value -> value.component().equals("ui.Text")).findFirst().orElseThrow();
        var button = inspection.nodes().stream()
                .filter(value -> value.component().equals("ui.Button")).findFirst().orElseThrow();
        var textDescriptor = UiCompilerWorkspace.queryNode(DEAL, UI, PACK, "./ui.pack", text.id())
                .allowedOperations().stream()
                .filter(value -> value.operation().equals(UiCompilerWorkspace.REPLACE_SUBTREE))
                .findFirst().orElseThrow();
        var buttonDescriptor = UiCompilerWorkspace.queryNode(DEAL, UI, PACK, "./ui.pack", button.id())
                .allowedOperations().stream()
                .filter(value -> value.operation().equals(UiCompilerWorkspace.SET_PROPERTY))
                .findFirst().orElseThrow();
        var precondition = new CompilerProtocol.ChangeSetPrecondition(
                inspection.sourceDigest(), Map.of(
                        text.id().value(), textDescriptor.targetFingerprint(),
                        button.id().value(), buttonDescriptor.targetFingerprint()));
        var changeInspection = UiCompilerWorkspace.inspectChange(
                DEAL, UI, PACK, "./ui.pack", inspection.sourceDigest(), List.of(text.id(), button.id()),
                List.of(UiCompilerWorkspace.REPLACE_SUBTREE, UiCompilerWorkspace.SET_PROPERTY));
        var staged = UiCompilerWorkspace.stageChange(
                DEAL, UI, PACK, "./ui.pack", precondition, changeInspection, List.of(
                        new UiCompilerWorkspace.ReplaceSubtree(text.id(), "ui.Unknown(value: state.title)"),
                        new UiCompilerWorkspace.SetProperty(button.id(), "text", "\"Preserved\"")));
        check(!staged.accepted(), "invalid UI subtree must keep the candidate staged");
        var grant = CanonicalCompiler.expandRepairScope(staged.workspace(), staged.workspace().workspaceDigest(), List.of());
        var staleDeal = UiCompilerWorkspace.applyRepairTransaction(DEAL + "\n", UI, PACK, "./ui.pack", staged.workspace(), grant, List.of());
        check(!staleDeal.accepted() && staleDeal.source().equals(UI)
                        && staleDeal.workspace().equals(staged.workspace()) && staleDeal.diagnostics().getFirst().code().equals("CP2021"),
                "UI grant must be rejected before changes when the DEAL context changes");
        var stalePack = UiCompilerWorkspace.applyRepairTransaction(DEAL, UI, PACK + "\n", "./ui.pack", staged.workspace(), grant, List.of());
        check(!stalePack.accepted() && stalePack.workspace().equals(staged.workspace()), "pack changes invalidate UI workspace grants");
        var rejected = staged.workspace().slots().stream()
                .filter(value -> value.status() == CompilerProtocol.RepairSlotStatus.REJECTED)
                .findFirst().orElseThrow();
        check(staged.workspace().slots().stream().anyMatch(value ->
                        value.status() == CompilerProtocol.RepairSlotStatus.STAGED
                                && value.payload().containsValue("\"Preserved\"")),
                "independent valid UI payload must be staged and unavailable to repair");
        var repaired = UiCompilerWorkspace.patchRepairWorkspace(
                DEAL, UI, PACK, "./ui.pack", staged.workspace(), List.of(
                        new CompilerProtocol.SlotPatch(rejected.slotId(),
                                Map.of("source", "ui.Text(value: \"Repaired\")"))));
        check(repaired.accepted(), "narrow UI slot patch must commit: " + repaired.diagnostics());
        check(repaired.source().contains("Repaired") && repaired.source().contains("Preserved"),
                "repaired and sealed UI payloads must both reach canonical source");
    }

    private static void repairCanAllocateNewUiNodeSlot() {
        String ui = UI.replace("ui.Column(onClick: action app.IncrementAction {})", "ui.Column()");
        var inspection = UiCompilerWorkspace.inspect(DEAL, ui, PACK, "./ui.pack");
        var button = inspection.nodes().stream().filter(n -> n.component().equals("ui.Button")).findFirst().orElseThrow();
        var precondition = new CompilerProtocol.ChangeSetPrecondition(inspection.sourceDigest(),
                Map.of(button.id().value(), button.fingerprint()));
        var scope = UiCompilerWorkspace.inspectChange(DEAL, ui, PACK, "./ui.pack", inspection.sourceDigest(),
                List.of(button.id()), List.of(UiCompilerWorkspace.REPLACE_SUBTREE));
        var original = UiCompilerWorkspace.stageChange(DEAL, ui, PACK, "./ui.pack", precondition, scope,
                List.of(new UiCompilerWorkspace.ReplaceSubtree(button.id(), "ui.Text(value: \"Preserved replacement\")")));
        check(!original.accepted(), "removing the last action binding requires repair");
        var permissions = UiCompilerWorkspace.inspectRepairInsertions(DEAL, ui, PACK, "./ui.pack", original.workspace());
        check(permissions.size() == 1, "only the untouched parent must receive insertion permission: " + permissions);
        var permission = permissions.getFirst();
        var expanded = UiCompilerWorkspace.expandRepairInsertion(DEAL, ui, PACK, "./ui.pack", original.workspace(),
                original.workspace().workspaceDigest(), permission.id());
        check(expanded.slots().size() == 2 && original.workspace().slots().size() == 1,
                "expansion creates a new compiler slot without changing the previous workspace");
        check(expanded.repairRound() == original.workspace().repairRound(), "scope expansion is not semantic repair");
        check(expanded.slots().getFirst().payloadFingerprint().equals(original.workspace().slots().getFirst().payloadFingerprint()),
                "expansion must preserve the original candidate operation");
        check(UiCompilerWorkspace.inspectRepairInsertions(DEAL, ui, PACK, "./ui.pack", expanded).isEmpty(),
                "an unresolved insertion must not allocate more placeholders");
        boolean stale = false;
        try { UiCompilerWorkspace.expandRepairInsertion(DEAL, ui, PACK, "./ui.pack", expanded,
                original.workspace().workspaceDigest(), permission.id()); }
        catch (IllegalArgumentException expected) { stale = true; }
        check(stale, "stale insertion permission must fail before mutation");
        var offer = CanonicalCompiler.inspectRepair(expanded);
        var grant = CanonicalCompiler.expandRepairScope(expanded, expanded.workspaceDigest(),
                offer.expansions().stream().map(deal.amend.RepairWorkspaceProtocol.Expansion::id).toList());
        var newSlot = expanded.slots().getLast();
        var bad = UiCompilerWorkspace.applyRepairTransaction(DEAL, ui, PACK, "./ui.pack", expanded, grant,
                List.of(new CompilerProtocol.SlotPatch(newSlot.slotId(), Map.of("index", "2", "source", "ui.Text(value: 123)"))));
        check(!bad.accepted() && bad.source().equals(ui), "invalid inserted node must roll back canonical UI");
        var good = UiCompilerWorkspace.applyRepairTransaction(DEAL, ui, PACK, "./ui.pack", expanded, grant,
                List.of(new CompilerProtocol.SlotPatch(newSlot.slotId(), Map.of("index", "2", "source",
                        "ui.Button(text: \"Increment\", onClick: action app.IncrementAction {})"))));
        check(good.accepted(), "granted new node must fulfill the missing binding: " + good.diagnostics());
        check(good.source().contains("Preserved replacement") && good.source().contains("Increment"),
                "new node and previous candidate must commit together");
    }

    private static void identitiesAreDeterministicAndCommentIndependent() {
        var first = UiCompilerWorkspace.inspect(DEAL, UI, PACK, "./ui.pack");
        var second = UiCompilerWorkspace.inspect(DEAL, UI.replace("// @ui-root", "// ignored\n// @ui-root"), PACK, "./ui.pack");
        check(first.diagnostics().isEmpty(), "base UI must compile: " + first.diagnostics());
        check(first.views().get(0).id().equals(second.views().get(0).id()), "view identity must not come from comments");
        check(!first.nodes().get(0).id().equals(second.nodes().get(0).id()), "node identity is scoped to source revision");
    }

    private static void subtreeRepairIsAtomicAndScoped() {
        var inspection = UiCompilerWorkspace.inspect(DEAL, UI, PACK, "./ui.pack");
        var text = inspection.nodes().stream().filter(value -> value.component().equals("ui.Text")).findFirst().orElseThrow();
        var rejected = UiCompilerWorkspace.apply(
                DEAL, UI, PACK, "./ui.pack", inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.ReplaceSubtree(text.id(), "ui.Unknown(value: state.title)")));
        check(!rejected.accepted(), "unknown component must reject");
        check(rejected.source().equals(UI), "rejected UI edit must roll back");
        check(rejected.diagnostics().stream().allMatch(value -> value.ownerId().equals(text.id())),
                "repair must remain scoped to rejected node");

        var accepted = UiCompilerWorkspace.apply(
                DEAL, UI, PACK, "./ui.pack", inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.ReplaceSubtree(text.id(), "ui.Text(value: \"Updated\")")));
        check(accepted.accepted(), "valid subtree replacement must commit: " + accepted.diagnostics());
        check(accepted.source().contains("Updated"), "replacement must be projected to source");
        check(accepted.source().contains("ui.Button"), "unrelated sibling must be preserved");
    }

    private static void propertyEditPreservesSiblings() {
        var inspection = UiCompilerWorkspace.inspect(DEAL, UI, PACK, "./ui.pack");
        var button = inspection.nodes().stream().filter(value -> value.component().equals("ui.Button")).findFirst().orElseThrow();
        var result = UiCompilerWorkspace.apply(
                DEAL, UI, PACK, "./ui.pack", inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.SetProperty(button.id(), "text", "\"Increment\"")));
        check(result.accepted(), "property edit must compile: " + result.diagnostics());
        check(result.source().contains("text: \"Increment\""), "property expression must change");
        check(result.source().contains("state.title"), "sibling state binding must remain");
    }

    private static void typeMismatchPublishesExpectedAndActualTypes() {
        var inspection = UiCompilerWorkspace.inspect(DEAL, UI, PACK, "./ui.pack");
        var text = inspection.nodes().stream()
                .filter(value -> value.component().equals("ui.Text"))
                .findFirst().orElseThrow();
        var result = UiCompilerWorkspace.apply(
                DEAL, UI, PACK, "./ui.pack", inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.ReplaceSubtree(
                        text.id(), "ui.Text(value: \"Count \" + state.count)")));
        var diagnostic = result.diagnostics().stream()
                .filter(value -> value.code().equals("UI2020"))
                .findFirst().orElseThrow();
        check(diagnostic.expected().equals("string"),
                "binary mismatch must publish the left operand type");
        check(diagnostic.actual().equals("number"),
                "binary mismatch must publish the right operand type");
        check(diagnostic.message().contains("no implicit coercion"),
                "binary mismatch must explain the Deal UI coercion invariant");
    }

    private static void absentDeclaredPropertyCanBeInserted() {
        var inspection = UiCompilerWorkspace.inspect(DEAL, UI, PACK, "./ui.pack");
        var text = inspection.nodes().stream().filter(value -> value.component().equals("ui.Text")).findFirst().orElseThrow();
        check(text.writableProperties().contains("tone"), "inspection must expose the complete component property contract");
        var result = UiCompilerWorkspace.apply(
                DEAL, UI, PACK, "./ui.pack", inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.SetProperty(text.id(), "tone", "\"accent\"")));
        check(result.accepted(), "declared property insertion must compile: " + result.diagnostics());
        check(result.source().contains("value: state.title, tone: \"accent\""),
                "new property must be inserted into the existing component call");
    }

    private static void staleNodeCannotModifyNewRevision() {
        var inspection = UiCompilerWorkspace.inspect(DEAL, UI, PACK, "./ui.pack");
        var text = inspection.nodes().stream().filter(value -> value.component().equals("ui.Text")).findFirst().orElseThrow();
        var first = UiCompilerWorkspace.apply(
                DEAL, UI, PACK, "./ui.pack", inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.ReplaceSubtree(text.id(), "ui.Text(value: \"One\")")));
        check(first.accepted(), "first revision must compile");
        var stale = UiCompilerWorkspace.apply(
                DEAL, first.source(), PACK, "./ui.pack", first.sourceDigest(),
                List.of(new UiCompilerWorkspace.ReplaceSubtree(text.id(), "ui.Text(value: \"Two\")")));
        check(!stale.accepted(), "old node id must be invalid after revision");
        check(stale.diagnostics().get(0).code().equals("CP1003"), "stale node diagnostic must be stable");
    }

    private static void childInsertionUsesTheActualChildBlock() {
        var inspection = UiCompilerWorkspace.inspect(DEAL, UI, PACK, "./ui.pack");
        var column = inspection.nodes().stream().filter(value -> value.component().equals("ui.Column")).findFirst().orElseThrow();
        var result = UiCompilerWorkspace.apply(
                DEAL, UI, PACK, "./ui.pack", inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.InsertChild(column.id(), column.children().size(),
                        "ui.Text(value: \"Inserted\")")));
        check(result.accepted(), "child insertion must compile: " + result.diagnostics());
        check(result.source().contains("action app.IncrementAction {}"), "action object must remain intact");
        check(result.source().indexOf("Inserted") > result.source().indexOf("ui.Button"),
                "new child must be inserted in the component child block");
    }

    private static void parserGeometryIgnoresQuotedAndCommentDelimiters() {
        String source=UI.replace("ui.Column(onClick:","ui.Column(/* ) } 😀 */ onClick:")
                .replace("ui.Text(value: state.title)","ui.Text(value: \"😀 ) } { (\" /* ) } */)");
        var inspection=UiCompilerWorkspace.inspect(DEAL,source,PACK,"./ui.pack");
        check(inspection.diagnostics().isEmpty(),"delimiter fixture checks");
        var text=inspection.nodes().stream().filter(n->n.component().equals("ui.Text")).findFirst().orElseThrow();
        var property=UiCompilerWorkspace.apply(DEAL,source,PACK,"./ui.pack",inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.SetProperty(text.id(),"tone","\"accent\"")));
        check(property.accepted()&&property.source().contains("/* ) } */"),"parser argument end preserves comment delimiters");
        var column=inspection.nodes().stream().filter(n->n.component().equals("ui.Column")).findFirst().orElseThrow();
        var child=UiCompilerWorkspace.apply(DEAL,source,PACK,"./ui.pack",inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.InsertChild(column.id(),column.children().size(),"ui.Text(value: \"last\")")));
        check(child.accepted()&&child.source().indexOf("\"last\"")>child.source().indexOf("ui.Button"),"parser body envelope ignores nested action/string/comment braces");
    }

    private static void elseWhenEditsUseAuthoredSpans() {
        String nested = "When(state.count === 1) { ui.Text(value: \"One\") } Else { ui.Text(value: \"Many\") }";
        String source = UI.replace("ui.Text(value: state.title)",
                "When(state.count === 0) { ui.Text(value: \"Zero\") } Else /* 😀 { */ " + nested);
        var inspection = UiCompilerWorkspace.inspect(DEAL, source, PACK, "./ui.pack");
        check(inspection.diagnostics().isEmpty(), "Else When fixture checks: " + inspection.diagnostics());
        var inner = inspection.nodes().stream().filter(n -> n.kind().equals("when")).findFirst().orElseThrow();
        check(UiCompilerWorkspace.queryNode(DEAL, source, PACK, "./ui.pack", inner.id()).source().equals(nested),
                "the inner When range must exclude Else, intervening trivia and the following sibling");
        var lastLeaf = inner.children().getLast();
        var property = UiCompilerWorkspace.apply(DEAL, source, PACK, "./ui.pack", inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.SetProperty(lastLeaf, "value", "\"Other\"")));
        check(property.accepted() && property.source().equals(source.replace("\"Many\"", "\"Other\"")),
                "property edit must preserve the authored shorthand and all siblings");
        var replaced = UiCompilerWorkspace.apply(DEAL, source, PACK, "./ui.pack", inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.ReplaceSubtree(inner.id(), "ui.Text(value: \"Other\")")));
        check(replaced.accepted() && replaced.source().matches(java.util.regex.Pattern.quote(source.substring(0, source.indexOf(nested)))
                        + "\\{\\s*" + java.util.regex.Pattern.quote("ui.Text(value: \"Other\")") + "\\s*}"
                        + java.util.regex.Pattern.quote(source.substring(source.indexOf(nested) + nested.length()))),
                "replacement must create a braced else body without changing surrounding source: " + replaced.diagnostics());
        var removed = UiCompilerWorkspace.apply(DEAL, source, PACK, "./ui.pack", inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.RemoveNode(inner.id())));
        check(removed.accepted() && removed.source().equals(source.replace(nested, "{}")),
                "removing the nested When must leave a valid empty else body");
        var column = inspection.nodes().stream().filter(n -> n.component().equals("ui.Column")).findFirst().orElseThrow();
        var moved = UiCompilerWorkspace.apply(DEAL, source, PACK, "./ui.pack", inspection.sourceDigest(),
                List.of(new UiCompilerWorkspace.MoveNode(inner.id(), column.id(), column.children().size())));
        check(moved.accepted() && moved.source().contains("Else /* 😀 { */ {}")
                        && moved.source().indexOf(nested) > moved.source().indexOf("ui.Button"),
                "moving a shorthand branch must leave an empty else and preserve the moved subtree");
        for (String malformed : List.of("Else ui.Text(value: \"Other\")", "Else When(state.count === 1) ui.Text(value: \"One\")", "Else", "Else \"When\"")) {
            try {
                UiParser.parseViews(java.nio.file.Path.of("app.dealui"), source.replace("Else /* 😀 { */ " + nested, malformed));
                throw new AssertionError("Invalid Else admitted: " + malformed);
            } catch (UiDiagnostic expected) {
                check(expected.code().equals("UI1009"), "invalid else syntax rejects: " + malformed);
            }
        }
    }

    private static void canonicalFacadeBlocksCrossArtifactMismatch() {
        var accepted = CanonicalCompiler.inspectCanonicalApp(DEAL, UI, PACK, "./ui.pack");
        check(accepted.valid(), "canonical pair must compile: " + accepted.diagnostics());
        String incompatible = DEAL.replace("title: string ;", "label: string;")
                .replace("title: \"Ready\"", "label: \"Ready\"")
                .replace("title: state.title", "label: state.label");
        var rejected = CanonicalCompiler.inspectCanonicalApp(incompatible, UI, PACK, "./ui.pack");
        check(!rejected.valid(), "UI binding absent from changed interface must reject");
        check(rejected.diagnostics().stream().anyMatch(value -> value.code().startsWith("UI")),
                "cross-artifact rejection must retain Deal UI diagnostic");
        var scoped = rejected.dealUi().diagnostics().get(0).repairScopes().get(0);
        var repaired = UiCompilerWorkspace.apply(
                incompatible, UI, PACK, "./ui.pack", rejected.dealUi().sourceDigest(),
                List.of(new UiCompilerWorkspace.ReplaceSubtree(
                        scoped.ownerId(), "ui.Text(value: state.label)")));
        check(repaired.accepted(), "semantic-invalid UI must remain locally repairable: " + repaired.diagnostics());
    }

    private static void ancestorSubtreeCanRepairDescendantInterfaceErrors() {
        String incompatible = DEAL.replace("title: string ;", "label: string;")
                .replace("title: \"Ready\"", "label: \"Ready\"")
                .replace("title: state.title", "label: state.label");
        var inspection = UiCompilerWorkspace.inspect(incompatible, UI, PACK, "./ui.pack");
        check(!inspection.diagnostics().isEmpty(), "changed interface must invalidate the old descendant binding");
        var column = inspection.nodes().stream()
                .filter(value -> value.component().equals("ui.Column")).findFirst().orElseThrow();
        var descriptor = UiCompilerWorkspace.queryNode(
                        incompatible, UI, PACK, "./ui.pack", column.id()).allowedOperations().stream()
                .filter(value -> value.operation().equals(UiCompilerWorkspace.REPLACE_SUBTREE))
                .findFirst().orElseThrow();
        var precondition = new CompilerProtocol.ChangeSetPrecondition(
                inspection.sourceDigest(), Map.of(column.id().value(), descriptor.targetFingerprint()));
        var repaired = UiCompilerWorkspace.applyChecked(
                incompatible, UI, PACK, "./ui.pack", precondition,
                List.of(new UiCompilerWorkspace.ReplaceSubtree(column.id(), """
                        ui.Column(onClick: action app.IncrementAction {}) {
                          ui.Text(value: state.label)
                          ui.Button(text: "Add", onClick: action app.IncrementAction {})
                        }
                        """)));
        check(repaired.accepted(),
                "a compiler-inspected parent subtree must be able to repair its invalid descendant: "
                        + repaired.diagnostics());
    }

    private static void effectPoliciesMustProveTheyCannotStartWithoutAnEffect() {
        String base = DEAL + "\nexport class EffectCommand {operation: string; key: string; delayMillis: number; cancellationMode: string;}\n";
        String start = "{operation: \"start\", key: \"work\", delayMillis: 0, cancellationMode: \"none\"}";
        String none = start.replace("\"start\"", "\"none\"");
        String cancel = start.replace("\"start\"", "\"cancel\"");
        String helper = "function makeCommand(): EffectCommand {return " + start + ";}\n";
        String policy = "// @ui-effect-policy\nexport function policy(state: AppState, action: IncrementAction): EffectCommand { ";
        String fallback = " return " + none + ";";
        for (String body : List.of("return " + start + ";", "let command: EffectCommand = " + start + "; return command;",
                "return makeCommand();", "return state.count === 0 ? makeCommand() : makeCommand();",
                "return " + start.replace("\"start\"", "state.title") + ";",
                "{return " + start + ";}", "while (state.count === 0) {return " + start + ";}" + fallback,
                "for (let i: number = 0; i < state.count; i++) {return " + start + ";}" + fallback,
                "let items: number[] = [1]; for (const item of items) {return " + start + ";}" + fallback,
                "try {return " + start + ";} catch (e) {return " + none + ";}",
                "try {return " + none + ";} catch (e) {return " + start + ";}",
                "if (state.count === 0) return " + none + "; else if (state.count === 1) return makeCommand();" + fallback)) {
            var rejected = CanonicalCompiler.inspectCanonicalApp(base + helper + policy + body + " }", UI, PACK, "./ui.pack");
            check(!rejected.valid() && rejected.diagnostics().stream().anyMatch(d -> d.code().equals("UI2040")),
                    "may-start policy without effect must reject: " + body + " " + rejected.diagnostics());
        }
        for (String body : List.of("return " + none + ";", "return " + cancel + ";",
                "if (state.count === 0) return " + cancel + ";" + fallback,
                "let nested = (): EffectCommand => {return " + start + ";};" + fallback)) {
            var accepted = CanonicalCompiler.inspectCanonicalApp(base + policy + body + " }", UI, PACK, "./ui.pack");
            check(accepted.valid(), "proven non-starting policy must pass: " + accepted.diagnostics());
        }
        String effect = "// @ui-effect\nexport async function run(state: AppState, action: IncrementAction): Promise<IncrementAction> {return {};}\n";
        check(CanonicalCompiler.inspectCanonicalApp(base + helper + effect + policy + "return makeCommand(); }", UI, PACK, "./ui.pack").valid(),
                "dynamic policy is valid with a matching effect");
        var module = CanonicalCompiler.queryDealModule(base);
        var precondition = new CompilerProtocol.ChangeSetPrecondition(module.revision().sourceDigest(),
                Map.of(module.ownerId().value(), module.allowedOperations().getFirst().targetFingerprint()));
        var edit = new deal.amend.AmendWorkspace.AddDeclaration(module.ownerId(),
                policy + "let command: EffectCommand = " + start + "; return command; }");
        var direct = CanonicalCompiler.applyDealChangeChecked(base, precondition, List.of(edit));
        check(!direct.accepted() && direct.source().equals(base) && direct.diagnostics().stream()
                .anyMatch(d -> d.code().equals("UI2040")), "unchecked policy cannot enter through a DEAL edit");
        var inspection = CanonicalCompiler.inspectDealChange(base, module.revision().sourceDigest(), List.of(module.ownerId()),
                List.of(deal.amend.AmendWorkspace.ADD_DECLARATION));
        var staged = CanonicalCompiler.stageDealChange(base, precondition, inspection, List.of(edit));
        check(!staged.accepted() && staged.diagnostics().stream().anyMatch(d -> d.code().equals("UI2040")),
                "staged DEAL edit uses the same policy rule");
        var repaired = CanonicalCompiler.patchDealRepairWorkspace(base, staged.workspace(), List.of(new CompilerProtocol.SlotPatch(
                staged.workspace().slots().getFirst().slotId(), Map.of("declaration", policy + "return " + none + "; }"))));
        check(repaired.accepted(), "narrow repair can prove policy non-starting: " + repaired.diagnostics());
    }

    private static void handlerMarkersBelongToOuterDeclarations() {
        for (String newline : List.of("\n", "\r\n", "\r")) {
            String splitExport = DEAL.replace("export function update", "export\nfunction update")
                    .replace("\n", newline);
            check(CanonicalCompiler.inspectCanonicalApp(splitExport, UI, PACK, "./ui.pack").valid(),
                    "marker before export attaches across line breaks");
        }
        for (String prefix : List.of("export\n// @ui-update\nfunction update",
                "export /*\n// @ui-update\n*/ function update",
                "export\nfunction update")) {
            String source = DEAL.replace("// @ui-update\nexport function update", prefix);
            var result = CanonicalCompiler.inspectCanonicalApp(source, UI, PACK, "./ui.pack");
            check(!result.valid() && result.diagnostics().stream().anyMatch(d -> d.code().equals("UI2005")),
                    "marker inside export cannot attach: " + result.diagnostics());
        }
        String literal = "export function text(): string { return `first\n// @ui-update\nlast`; }";
        check(UiSourceGenerator.compilerSource(literal).equals(literal), "compiler projection preserves template text");
        String hidden = DEAL.replace("// @ui-update\n", literal + "\n/*\n// @ui-update\n*/\n");
        check(!CanonicalCompiler.inspectCanonicalApp(hidden, UI, PACK, "./ui.pack").valid(), "block comment marker is not a directive");
    }

    private static void initializerMustMatchTheGeneratedBridge() {
        String initializer = "export function initialState(): AppState { return {title: \"Ready\", count: 0}; }";
        for (String invalid : List.of("", initializer.replace("export ", ""),
                initializer.replace("initialState()", "initialState(seed: number)"),
                initializer.replace("function", "async function").replace(": AppState", ": Promise<AppState>"),
                "export function initialState(): number { return 0; }",
                "export function initialState(): AppState | null { return null; }",
                "export class Lookalike { title: string; count: number; }\n"
                    + initializer.replace(": AppState", ": Lookalike"))) {
            var result = CanonicalCompiler.inspectCanonicalApp(DEAL.replace(initializer, invalid), UI, PACK, "./ui.pack");
            check(!result.valid() && result.diagnostics().stream().anyMatch(d -> d.code().equals("UI2062")
                    && d.range().file().equals("/generated/app.deal") && d.expected().contains("(): AppState")),
                    "initializer must match the root nominal signature: " + result.diagnostics());
        }
        var base = deal.amend.AmendWorkspace.inspect(DEAL, "/generated/app.deal");
        var initial = base.symbols().stream().filter(s -> s.name().equals("initialState")).findFirst().orElseThrow();
        var precondition = new CompilerProtocol.ChangeSetPrecondition(base.sourceDigest(),
                Map.of(initial.id().value(), initial.fingerprint()));
        var edit = new deal.amend.AmendWorkspace.ReplaceDeclaration(initial.id(), initializer.replace("export ", ""));
        var direct = CanonicalCompiler.applyDealChangeChecked(DEAL, precondition, List.of(edit));
        check(!direct.accepted() && direct.source().equals(DEAL) && direct.diagnostics().stream()
                .anyMatch(d -> d.code().equals("UI2062") && d.ownerId().equals(initial.id())), "direct edit rolls back");
        var inspection = CanonicalCompiler.inspectDealChange(DEAL, base.sourceDigest(), List.of(initial.id()),
                List.of(deal.amend.AmendWorkspace.REPLACE_DECLARATION));
        var staged = CanonicalCompiler.stageDealChange(DEAL, precondition, inspection, List.of(edit));
        check(!staged.accepted() && staged.source().equals(DEAL) && staged.diagnostics().stream()
                .anyMatch(d -> d.code().equals("UI2062")), "staging rejects the same invalid candidate");
        var repaired = CanonicalCompiler.patchDealRepairWorkspace(DEAL, staged.workspace(), List.of(
                new CompilerProtocol.SlotPatch(staged.workspace().slots().getFirst().slotId(), Map.of("declaration", initializer.replace("Ready", "Repaired")))));
        check(repaired.accepted(), "initializer repair commits: " + repaired.diagnostics());
    }

    private static void canonicalDealChangeRequiresAnnotatedUpdateHandlers() {
        String bootstrap = """
                export class AppState { title: string ; }
                export function initialState(): AppState { return {title: ""}; }
                """;
        var inspected = deal.amend.AmendWorkspace.inspect(
                bootstrap, "/generated/app.deal", DealUiDealSource.ADAPTER);
        var module = CanonicalCompiler.queryDealModule(bootstrap);
        var state = inspected.symbols().stream().filter(value -> value.name().equals("AppState")).findFirst().orElseThrow();
        var initial = inspected.symbols().stream().filter(value -> value.name().equals("initialState")).findFirst().orElseThrow();
        var body = inspected.nodes().stream().filter(value -> value.ownerId().equals(initial.id())).findFirst().orElseThrow();
        var stateSlice = CanonicalCompiler.queryDealSymbol(bootstrap, state.id());
        var bodySlice = CanonicalCompiler.queryDealNode(bootstrap, body.id());
        Map<String, String> fingerprints = Map.of(
                module.ownerId().value(), module.allowedOperations().get(0).targetFingerprint(),
                state.id().value(), stateSlice.allowedOperations().get(0).targetFingerprint(),
                body.id().value(), bodySlice.allowedOperations().get(0).targetFingerprint());
        List<deal.amend.AmendWorkspace.Operation> missingDirective = List.of(
                new deal.amend.AmendWorkspace.ReplaceDeclaration(
                        state.id(), "export class AppState { count: number ; }"),
                new deal.amend.AmendWorkspace.ReplaceFunctionBody(
                        body.id(), "return {count: 0};"),
                new deal.amend.AmendWorkspace.AddDeclaration(
                        module.ownerId(), "export class IncrementAction {}"),
                new deal.amend.AmendWorkspace.AddDeclaration(
                        module.ownerId(), "export function update(state: AppState, action: IncrementAction): AppState { return {count: state.count + 1}; }"));
        var rejected = CanonicalCompiler.applyDealChangeChecked(
                bootstrap, new CompilerProtocol.ChangeSetPrecondition(inspected.sourceDigest(), fingerprints), missingDirective);
        check(!rejected.accepted(), "unannotated canonical update must reject");
        check(rejected.source().equals(bootstrap), "framework-contract rejection must roll back the whole ChangeSet");
        check(rejected.diagnostics().stream().anyMatch(value -> value.code().equals("UI2060")),
                "missing update annotation must have a stable diagnostic");

        List<deal.amend.AmendWorkspace.Operation> orphanAction = List.of(
                missingDirective.get(0), missingDirective.get(1), missingDirective.get(2));
        var orphanRejected = CanonicalCompiler.applyDealChangeChecked(
                bootstrap, new CompilerProtocol.ChangeSetPrecondition(inspected.sourceDigest(), fingerprints), orphanAction);
        check(!orphanRejected.accepted(), "an exported nominal action without a handler must reject");
        check(orphanRejected.source().equals(bootstrap), "an orphan action must roll back the whole ChangeSet");
        check(orphanRejected.diagnostics().stream().anyMatch(value ->
                        value.code().equals("UI2060") && value.message().contains("IncrementAction")),
                "the orphan action diagnostic must identify the missing handler");

        List<deal.amend.AmendWorkspace.Operation> misplacedDirective = List.of(
                missingDirective.get(0), missingDirective.get(1), missingDirective.get(2),
                new deal.amend.AmendWorkspace.AddDeclaration(
                        module.ownerId(), "export function update(state: AppState, action: IncrementAction): AppState {\n  // @ui-update\n  return {count: state.count + 1};\n}"));
        var misplacedRejected = CanonicalCompiler.applyDealChangeChecked(
                bootstrap, new CompilerProtocol.ChangeSetPrecondition(inspected.sourceDigest(), fingerprints), misplacedDirective);
        var misplacedDiagnostic = misplacedRejected.diagnostics().stream()
                .filter(value -> value.code().equals("UI2060")).findFirst().orElseThrow();
        check(misplacedDiagnostic.message().contains("inside function"),
                "a misplaced marker must explain the actual location: " + misplacedDiagnostic);
        check(misplacedDiagnostic.expected().contains("immediately before export function update"),
                "a misplaced marker must publish the exact repair contract");
        check(misplacedDiagnostic.actual().equals("marker inside function body"),
                "a misplaced marker must expose structured actual placement");

        List<deal.amend.AmendWorkspace.Operation> malformedHandler = List.of(
                missingDirective.get(0), missingDirective.get(1), missingDirective.get(2),
                new deal.amend.AmendWorkspace.AddDeclaration(
                        module.ownerId(), "// @ui-update\nexport function update(state: AppState): AppState { return state; }"));
        var malformedRejected = CanonicalCompiler.applyDealChangeChecked(
                bootstrap, new CompilerProtocol.ChangeSetPrecondition(inspected.sourceDigest(), fingerprints), malformedHandler);
        check(!malformedRejected.accepted(), "malformed framework handler must reject during the DEAL transaction");
        check(malformedRejected.source().equals(bootstrap), "malformed framework handler must roll back atomically");
        check(malformedRejected.diagnostics().stream().anyMatch(value -> value.code().equals("UI2034")),
                "malformed framework handler must expose its stable diagnostic before UI generation");

        List<deal.amend.AmendWorkspace.Operation> annotated = List.of(
                missingDirective.get(0), missingDirective.get(1), missingDirective.get(2),
                new deal.amend.AmendWorkspace.AddDeclaration(
                        module.ownerId(), "// @ui-update\nexport function update(state: AppState, action: IncrementAction): AppState { return {count: state.count + 1}; }"));
        var accepted = CanonicalCompiler.applyDealChangeChecked(
                bootstrap, new CompilerProtocol.ChangeSetPrecondition(inspected.sourceDigest(), fingerprints), annotated);
        check(accepted.accepted(), "annotated canonical update must commit: " + accepted.diagnostics());
    }

    private static void frameworkDiagnosticsUseCompilerOwnedRepairSlots() {
        String bootstrap = """
                export class AppState { title: string ; }
                export function initialState(): AppState { return {title: ""}; }
                """;
        var inspected = deal.amend.AmendWorkspace.inspect(
                bootstrap, "/generated/app.deal", DealUiDealSource.ADAPTER);
        var module = CanonicalCompiler.queryDealModule(bootstrap);
        var changeInspection = CanonicalCompiler.inspectDealChange(
                bootstrap, inspected.sourceDigest(), List.of(module.ownerId()),
                List.of(deal.amend.AmendWorkspace.ADD_DECLARATION));
        var precondition = new CompilerProtocol.ChangeSetPrecondition(
                inspected.sourceDigest(), Map.of(
                        module.ownerId().value(), module.allowedOperations().get(0).targetFingerprint()));
        var operations = List.of(
                new deal.amend.AmendWorkspace.AddDeclaration(
                        module.ownerId(), "export class IncrementAction {}"),
                new deal.amend.AmendWorkspace.AddDeclaration(
                        module.ownerId(),
                        "export function update(state: AppState, action: IncrementAction): AppState { return state; }"));
        var staged = CanonicalCompiler.stageDealChange(
                bootstrap, precondition, changeInspection, operations);
        check(!staged.accepted(), "UI2060 must reject inside the compiler-owned workspace");
        check(staged.diagnostics().stream().anyMatch(value -> value.code().equals("UI2060")),
                "workspace must retain the framework diagnostic");
        var rejected = staged.workspace().slots().stream()
                .filter(value -> value.status() == CompilerProtocol.RepairSlotStatus.REJECTED)
                .toList();
        check(rejected.size() == 1 && rejected.get(0).payload().get("declaration").contains("function update"),
                "only the unannotated handler slot must remain writable: " + staged.workspace().slots());
        check(rejected.get(0).diagnostics().stream().anyMatch(value -> value.code().equals("UI2060"))
                        && rejected.get(0).diagnostics().stream().noneMatch(value -> value.code().equals("E3004")),
                "the active slot must expose dependency-aware framework diagnostics, not isolated false failures");
        var repaired = CanonicalCompiler.patchDealRepairWorkspace(
                bootstrap, staged.workspace(), List.of(new CompilerProtocol.SlotPatch(
                        rejected.get(0).slotId(), Map.of("declaration",
                                "// @ui-update\nexport function update(state: AppState, action: IncrementAction): AppState { return state; }"))));
        check(repaired.accepted(), "a narrow handler patch must commit the preserved action sibling: "
                + repaired.diagnostics());
        check(repaired.source().contains("class IncrementAction")
                        && repaired.source().contains("// @ui-update"),
                "the repaired candidate must retain both dependent declarations");
    }

    private static void borrowedMutationDiagnosticOwnsHandlerSlot() {
        String bootstrap = """
                export class AppState { count: number ; }
                export function initialState(): AppState { return {count: 0}; }
                """;
        var inspected = deal.amend.AmendWorkspace.inspect(
                bootstrap, "/generated/app.deal", DealUiDealSource.ADAPTER);
        var module = CanonicalCompiler.queryDealModule(bootstrap);
        var changeInspection = CanonicalCompiler.inspectDealChange(
                bootstrap, inspected.sourceDigest(), List.of(module.ownerId()),
                List.of(deal.amend.AmendWorkspace.ADD_DECLARATION));
        var precondition = new CompilerProtocol.ChangeSetPrecondition(
                inspected.sourceDigest(), Map.of(
                        module.ownerId().value(), module.allowedOperations().get(0).targetFingerprint()));
        var operations = List.of(
                new deal.amend.AmendWorkspace.AddDeclaration(
                        module.ownerId(), "export class DoneAction {}"),
                new deal.amend.AmendWorkspace.AddDeclaration(
                        module.ownerId(), """
                                // @ui-update
                                export function updateDone(state: AppState, action: DoneAction): AppState {
                                  let next: AppState = state;
                                  next.count = state.count + 1;
                                  return next;
                                }
                                """));
        var staged = CanonicalCompiler.stageDealChange(
                bootstrap, precondition, changeInspection, operations);
        var rejected = staged.workspace().slots().stream()
                .filter(value -> value.status() == CompilerProtocol.RepairSlotStatus.REJECTED)
                .toList();
        check(rejected.size() == 1
                        && rejected.get(0).payload().get("declaration").contains("function updateDone")
                        && rejected.get(0).diagnostics().stream().anyMatch(value -> value.code().equals("UI2050")),
                "borrowed mutation must open only its owning handler slot: " + staged.workspace().slots());
        check(staged.workspace().slots().get(0).status() == CompilerProtocol.RepairSlotStatus.STAGED,
                "the handler's action type must remain staged");
    }

    private static void semanticQueryScopesUiOperations() {
        var inspection = UiCompilerWorkspace.inspect(DEAL, UI, PACK, "./ui.pack");
        var button = inspection.nodes().stream()
                .filter(value -> value.component().equals("ui.Button"))
                .findFirst().orElseThrow();
        var slice = UiCompilerWorkspace.queryNode(DEAL, UI, PACK, "./ui.pack", button.id());
        check(slice.source().startsWith("ui.Button"), "node query must return only the selected subtree");
        check(slice.allowedOperations().stream()
                        .anyMatch(value -> value.operation().equals(UiCompilerWorkspace.SET_PROPERTY)),
                "component query must expose typed property editing");
        check(slice.allowedOperations().stream()
                        .noneMatch(value -> value.operation().equals(UiCompilerWorkspace.REPLACE_VIEW_BODY)),
                "node query must not authorize replacing its complete view");
    }

    private static void checkedUiChangesRequireQueriedFingerprint() {
        var inspection = UiCompilerWorkspace.inspect(DEAL, UI, PACK, "./ui.pack");
        var button = inspection.nodes().stream()
                .filter(value -> value.component().equals("ui.Button"))
                .findFirst().orElseThrow();
        var slice = UiCompilerWorkspace.queryNode(DEAL, UI, PACK, "./ui.pack", button.id());
        var descriptor = slice.allowedOperations().stream()
                .filter(value -> value.operation().equals(UiCompilerWorkspace.SET_PROPERTY))
                .findFirst().orElseThrow();
        var operation = new UiCompilerWorkspace.SetProperty(button.id(), "text", "\"Increment\"");

        var missing = UiCompilerWorkspace.applyChecked(
                DEAL, UI, PACK, "./ui.pack",
                new CompilerProtocol.ChangeSetPrecondition(inspection.sourceDigest(), Map.of()),
                List.of(operation));
        check(!missing.accepted() && missing.diagnostics().get(0).code().equals("CP1010"),
                "unqueried UI targets must not be writable");

        var accepted = UiCompilerWorkspace.applyChecked(
                DEAL, UI, PACK, "./ui.pack",
                new CompilerProtocol.ChangeSetPrecondition(
                        inspection.sourceDigest(),
                        Map.of(button.id().value(), descriptor.targetFingerprint())),
                List.of(operation));
        check(accepted.accepted(), "queried UI target must be writable: " + accepted.diagnostics());
        check(accepted.source().contains("text: \"Increment\""), "checked UI edit must commit");
    }

    private static void documentQueryAddsAndRemovesViewsAtomically() {
        String imports = """
                import * as app from "./app.deal";
                import * as ui from "./ui.pack";
                """;
        var slice = UiCompilerWorkspace.queryDocument(DEAL, imports, PACK, "./ui.pack");
        var descriptor = slice.allowedOperations().get(0);
        check(slice.source().isEmpty(), "document query must not expose the complete UI source");
        check(descriptor.operation().equals(UiCompilerWorkspace.ADD_VIEW),
                "document query must authorize only view insertion");
        String view = """
                // @ui-root
                export view App(state: app.AppState): View {
                  ui.Column() {
                    ui.Text(value: state.title)
                    ui.Button(text: "Add", onClick: action app.IncrementAction {})
                  }
                }
                """;
        var added = UiCompilerWorkspace.applyChecked(
                DEAL, imports, PACK, "./ui.pack",
                new CompilerProtocol.ChangeSetPrecondition(
                        slice.revision().sourceDigest(),
                        Map.of(slice.ownerId().value(), descriptor.targetFingerprint())),
                List.of(new UiCompilerWorkspace.AddView(slice.ownerId(), view)));
        check(added.accepted(), "a queried document must accept a complete checked view: " + added.diagnostics());
        var app = added.inspection().views().stream()
                .filter(value -> value.name().equals("App")).findFirst().orElseThrow();
        var removed = UiCompilerWorkspace.apply(
                DEAL, added.source(), PACK, "./ui.pack", added.sourceDigest(),
                List.of(new UiCompilerWorkspace.RemoveView(app.id())));
        check(!removed.accepted(), "removing the only root view must fail atomically");
        check(removed.source().equals(added.source()), "failed root removal must preserve the canonical source");
    }

    private static void unreachableActionDiagnosticIsComplete() {
        String deal = DEAL + """
                export class ResetAction {}
                // @ui-update
                export function reset(state: AppState, action: ResetAction): AppState {
                  return {title: state.title, count: 0};
                }
                """;
        String ui = """
                import * as app from "./app.deal";
                import * as ui from "./ui.pack";
                // @ui-root
                export view App(state: app.AppState): View {
                  ui.Column() { ui.Text(value: state.title) }
                }
                """;
        var diagnostic = UiCompilerWorkspace.inspect(deal, ui, PACK, "./ui.pack")
                .diagnostics().stream().filter(value -> value.code().equals("UI2006"))
                .findFirst().orElseThrow();
        check(diagnostic.message().contains("IncrementAction")
                        && diagnostic.message().contains("ResetAction"),
                "one reachability diagnostic must report every missing action binding: " + diagnostic);
        check(diagnostic.expected().contains("Bind every listed action"),
                "reachability repair must publish an actionable compiler contract");
    }

    private static void declaredHostCapabilityRequiresPackComponent() {
        String pack = """
                pack version "host-v1";
                export class ColumnProps {}
                export class ClockProps { onTick: Action; }
                export component Column(props: ColumnProps): View { children optional; }
                export component FrameClock(props: ClockProps): View {
                  event onTick(payload: number); capability "host.clock.frame";
                }
                """;
        String deal = "// generated-capability: clock.frame\n" + DEAL;
        String missing = """
                import * as app from "./app.deal";
                import * as ui from "./ui.pack";
                // @ui-root
                export view App(state: app.AppState): View {
                  ui.Column() {}
                }
                """;
        var diagnostic = UiCompilerWorkspace.inspect(deal, missing, pack, "./ui.pack")
                .diagnostics().stream().filter(value -> value.code().equals("UI2061"))
                .findFirst().orElseThrow();
        check(diagnostic.expected().contains(
                        "`onTick: action app.IncrementAction {}`")
                        && diagnostic.actual().equals("clock.frame"),
                "missing host capability must publish an exact compatible binding: " + diagnostic);

        String bound = """
                import * as app from "./app.deal";
                import * as ui from "./ui.pack";
                // @ui-root
                export view App(state: app.AppState): View {
                  ui.Column() {
                    ui.FrameClock(onTick: action app.IncrementAction {})
                  }
                }
                """;
        check(UiCompilerWorkspace.inspect(deal, bound, pack, "./ui.pack").diagnostics().isEmpty(),
                "a declared host capability must pass when its pack component is bound");

        String twoActions = deal + """
                export class ResetAction {}
                // @ui-update
                export function reset(state: AppState, action: ResetAction): AppState {
                  return {title: state.title, count: 0};
                }
                """;
        var choices = UiCompilerWorkspace.inspect(twoActions, missing, pack, "./ui.pack")
                .diagnostics().stream().filter(value -> value.code().equals("UI2061"))
                .findFirst().orElseThrow();
        check(!choices.expected().contains(" | ")
                        && choices.expected().contains("choose exactly one alternative per event")
                        && choices.expected().contains("`onTick: action app.IncrementAction {}`")
                        && choices.expected().contains("`onTick: action app.ResetAction {}`"),
                "alternatives must remain separate binding fragments, never a synthetic union expression");
        String bothBindings = bound.replace("ui.FrameClock(onTick: action app.IncrementAction {})",
                "ui.FrameClock(onTick: action app.IncrementAction {})\n"
                        + "ui.FrameClock(onTick: action app.ResetAction {})");
        check(UiCompilerWorkspace.inspect(twoActions, bothBindings, pack, "./ui.pack").diagnostics().isEmpty(),
                "both offered alternatives must parse and typecheck independently");

        String typedDeal = deal.replace(
                "export class IncrementAction {}",
                "export class IncrementAction { deltaMillis: number; }");
        String ignoredPayload = bound.replace(
                "action app.IncrementAction {}",
                "action app.IncrementAction { deltaMillis: 16 }");
        check(UiCompilerWorkspace.inspect(typedDeal, ignoredPayload, pack, "./ui.pack")
                        .diagnostics().stream().anyMatch(value -> value.code().equals("UI2052")),
                "a payload-bearing host event must reject action fields that ignore its payload");
        String consumedPayload = ignoredPayload.replace("deltaMillis: 16", "deltaMillis: payload");
        check(UiCompilerWorkspace.inspect(typedDeal, consumedPayload, pack, "./ui.pack").diagnostics().isEmpty(),
                "a payload-bearing host event must accept a compatible payload-derived action");
    }

    private static void hostReadinessUsesPackAndActionTypes() {
        String pack = """
                pack version "host-check";
                export class ClockProps { onTick: Action; }
                export component Clock(props: ClockProps): View {
                  event onTick(payload: number); capability "host.clock.minute";
                }
                """;
        var manifest = CanonicalCompiler.inspectComponentPack(pack);
        String source = "// generated-capability: clock.minute\n" + DEAL
                .replace("export class IncrementAction {}", "export class IncrementAction { text: string ; }");
        var blocked = CanonicalCompiler.inspectHostRequirements(CanonicalCompiler.extractAppInterface(source), manifest);
        check(blocked.size() == 1 && blocked.getFirst().supported() && !blocked.getFirst().ready()
                && !blocked.getFirst().missingEvents().isEmpty(), "missing payload type must block readiness");
        var ready = CanonicalCompiler.inspectHostRequirements(CanonicalCompiler.extractAppInterface(
                source.replace("text: string ;", "value: number;")), manifest);
        check(ready.getFirst().ready(), "compatible integer payload must unblock readiness");
        var unsupported = CanonicalCompiler.inspectHostRequirements(CanonicalCompiler.extractAppInterface(
                "// generated-capability: storage.private\n" + DEAL), manifest);
        check(!unsupported.getFirst().supported() && !unsupported.getFirst().ready(),
                "absent pack capability must never be advertised as constructible");
    }

    private static void capabilityTransactionsAndSchema() {
        String source = "// generated-capability: pointer\r\n" + DEAL;
        var app = CanonicalCompiler.extractAppInterface(source);
        check(app.rootState().equals("AppState") && app.actions().getFirst().name().equals("IncrementAction"),
                "UI owns root and action inference");
        check(!app.fingerprint().equals(CanonicalCompiler.extractAppInterface(source.replace(
                "count: number ;", "count: number ; label?: string;")).fingerprint()), "schema changes alter fingerprint");
        var module = CanonicalCompiler.queryDealModule(source);
        var descriptor = module.allowedOperations().stream().filter(op -> op.operation().equals(CanonicalCompiler.SET_CAPABILITIES)).findFirst().orElseThrow();
        var precondition = new CompilerProtocol.ChangeSetPrecondition(module.revision().sourceDigest(),
                Map.of(descriptor.targetId().value(), descriptor.targetFingerprint()));
        var change = CanonicalCompiler.inspectDealChange(source, precondition.baseDigest(), List.of(descriptor.targetId()),
                List.of(CanonicalCompiler.SET_CAPABILITIES, deal.amend.AmendWorkspace.ADD_DECLARATION));
        var valid = new CanonicalCompiler.SetCapabilities(descriptor.targetId(), List.of("pointer", "clock.frame", "clock.frame"));
        var accepted = CanonicalCompiler.applyDealChangeChecked(source, precondition, List.of(valid));
        check(accepted.accepted() && accepted.source().startsWith("// generated-capability: clock.frame\n// generated-capability: pointer\n"), "canonical capability edit");
        check(CanonicalCompiler.extractAppInterface(accepted.source()).capabilities().equals(List.of("clock.frame", "pointer")), "canonical schema capabilities");
        check(UiDiagnosticJson.encode(accepted).contains("\"appInterface\":"), "UI edit JSON retains app metadata");
        var sibling = new deal.amend.AmendWorkspace.AddDeclaration(descriptor.targetId(), "export class Extra {}");
        var invalid = new CanonicalCompiler.SetCapabilities(descriptor.targetId(), List.of("Clock Frame"));
        var staged = CanonicalCompiler.stageDealChange(source, precondition, change, List.of(sibling, invalid));
        check(!staged.accepted() && staged.source().equals(source), "mixed invalid capability edit rolls back");
        check(staged.workspace().slots().get(0).status() == CompilerProtocol.RepairSlotStatus.STAGED
                && staged.workspace().slots().get(1).status() == CompilerProtocol.RepairSlotStatus.REJECTED, "only invalid capability slot rejected");
        check(staged.diagnostics().getFirst().facts().reason().equals("amend.capability-set"), "UI owns capability diagnostic facts");
        var unauthorized = CanonicalCompiler.patchDealRepairWorkspace(source, staged.workspace(), List.of(
                new CompilerProtocol.SlotPatch("R1", Map.of("declaration", "export class Other {}"))));
        check(!unauthorized.accepted() && unauthorized.diagnostics().getFirst().code().equals("CP1024"), "staged sibling cannot be changed");
        var rejected = CanonicalCompiler.patchDealRepairWorkspace(source, staged.workspace(), List.of(
                new CompilerProtocol.SlotPatch("R2", Map.of("capabilities", "clock.frame, invalid"))));
        check(!rejected.accepted() && rejected.source().equals(source), "invalid repair stays staged");
        var repaired = CanonicalCompiler.patchDealRepairWorkspace(source, rejected.workspace(), List.of(
                new CompilerProtocol.SlotPatch("R2", Map.of("capabilities", "clock.frame"))));
        check(repaired.accepted() && repaired.source().contains("class Extra") && CanonicalCompiler.extractAppInterface(repaired.source()).capabilities().equals(List.of("clock.frame")), "repair commits both siblings");
        var duplicate = CanonicalCompiler.stageDealChange(source, precondition, change, List.of(valid,
                new deal.amend.AmendWorkspace.AddDeclaration(descriptor.targetId(), "export class AppState {}")));
        check(!duplicate.accepted() && duplicate.workspace().slots().get(0).status() == CompilerProtocol.RepairSlotStatus.STAGED
                && duplicate.workspace().slots().get(1).status() == CompilerProtocol.RepairSlotStatus.REJECTED, "duplicate class does not reject capability slot");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
