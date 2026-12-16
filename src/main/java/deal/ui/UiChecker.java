package deal.ui;

import deal.amend.ModuleComments;
import deal.ast.ArrayType;
import deal.ast.ClassDeclaration;
import deal.ast.ClassField;
import deal.ast.ExportDeclaration;
import deal.ast.FunctionDeclaration;
import deal.ast.Block;
import deal.ast.ForOfStatement;
import deal.ast.ForStatement;
import deal.ast.IfStatement;
import deal.ast.LiteralExpr;
import deal.ast.LiteralValue;
import deal.ast.NamedType;
import deal.ast.NullableType;
import deal.ast.ObjectLiteralExpr;
import deal.ast.ProgramNode;
import deal.ast.QualifiedType;
import deal.ast.ReturnStatement;
import deal.ast.StatementNode;
import deal.ast.TryStatement;
import deal.ast.TypeNode;
import deal.ast.WhileStatement;
import deal.semantic.CanonicalTypeText;
import deal.types.Type;
import deal.types.Types;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class UiChecker {
    private List<UiDiagnostic> collectedDiagnostics;
    private final Map<String, String> consumedSources = new LinkedHashMap<>();
    private final Map<String, String> typeNames = new LinkedHashMap<>();
    private final Map<String, String> declarations = new LinkedHashMap<>();
    private Map<String,Map<String,deal.amend.EffectAnalysis.ExternalMemory>> externalMemory = Map.of();
    void externalMemory(Map<String,Map<String,deal.amend.EffectAnalysis.ExternalMemory>> contracts) {
        externalMemory = Map.copyOf(contracts);
    }
    private deal.amend.SourceSnapshot checkedSource;
    private Path applicationFile;
    private UiCheckedSource.Annotations annotations;
    private final Map<String,Type> handlerTypeKeys=new LinkedHashMap<>();
    private UiSemanticContext semantics;
    private UiCheckedSource.ImportPolicy importPolicy=(file,imported,resolved)->{};
    void importPolicy(UiCheckedSource.ImportPolicy policy) { importPolicy=policy; }
    deal.amend.SourceSnapshot sourceSnapshot() { return checkedSource; }
    void frameworkSources(Path root) {
        try {
            declarations.put("ui/values.deal", java.nio.file.Files.readString(root.resolve("ui/values.deal")));
            declarations.put("host/storage.d.deal", java.nio.file.Files.readString(root.resolve("ui/host/storage.d.deal")));
        } catch (java.io.IOException failure) { throw new IllegalArgumentException("Missing framework sources", failure); }
    }
    void externalDeclarations(Map<String, String> declarations) {
        this.declarations.putAll(declarations);
    }

    public List<UiDiagnostic> diagnose(Path viewFile, UiModel.ViewModule module, Path dealFile,
                                      UiModel.DealModule deal, Map<String, UiModel.PackModule> packs) {
        if (collectedDiagnostics != null) throw new IllegalStateException("Nested diagnostic collection");
        collectedDiagnostics = new ArrayList<>();
        try {
            try { check(viewFile, module, dealFile, deal, packs); }
            catch (UiDiagnostic diagnostic) { collectedDiagnostics.add(diagnostic); }
            return List.copyOf(collectedDiagnostics);
        } finally { collectedDiagnostics = null; }
    }
    public UiModel.DealModule parseDeal(Path file, String source) {
        consumedSources.put(file.toString(), source);
        var snapshot = UiCheckedSource.check(file, source, declarations, consumedSources, importPolicy);
        var program = snapshot.modules().get(file.toAbsolutePath().normalize().toString()).ast();
        checkedSource = snapshot;
        applicationFile = file;
        annotations = new UiCheckedSource.Annotations(snapshot);
        handlerTypeKeys.clear();
        var module = dealModule(program, file, source);
        UiCheckedSource.handlers(snapshot, file.toAbsolutePath().normalize().toString(), module.handlers(), externalMemory);
        checkedSource = snapshot;
        return new UiModel.DealModule(module.classes(), module.functions(), module.handlers(), module.source(), module.imports());
    }

    public UiModel.CheckedProgram check(Path viewFile, UiModel.ViewModule viewModule, Path dealFile,
                                         UiModel.DealModule deal, Map<String, UiModel.PackModule> packs) {
        return check(viewFile, viewModule, dealFile, deal, packs, false);
    }

    public UiModel.CheckedProgram check(Path viewFile, UiModel.ViewModule viewModule, Path dealFile,
                                         UiModel.DealModule deal, Map<String, UiModel.PackModule> packs,
                                         boolean allowUnreachableUpdates) {
        consumedSources.put(viewFile.toString(), viewModule.source());
        packs.values().forEach(pack -> {
            pack.classes().values().forEach(clazz -> consumedSources.put(clazz.span().file().toString(), pack.source()));
            pack.components().values().forEach(component -> consumedSources.put(component.span().file().toString(), pack.source()));
        });
        try { return checkProgram(viewFile, viewModule, dealFile, deal, packs, allowUnreachableUpdates); }
        catch (UiDiagnostic failure) { throw failure.withSources(consumedSources); }
    }

    private UiModel.CheckedProgram checkProgram(Path viewFile, UiModel.ViewModule viewModule, Path dealFile,
            UiModel.DealModule deal, Map<String, UiModel.PackModule> packs, boolean allowUnreachableUpdates) {
        packs = UiNominals.packs(packs);
        Map<String, String> aliases = aliases(viewModule.imports());
        typeNames.clear();
        var packAliases = new LinkedHashMap<String, String>();
        for (var imported : viewModule.imports()) {
            var pack = packs.get(imported.specifier());
            if (pack == null) continue;
            String canonical = packAliases.computeIfAbsent(imported.specifier(), ignored -> imported.alias());
            for (String name : pack.classes().keySet()) typeNames.put(imported.alias() + "." + name, canonical + "." + name);
        }
        for (var pack : packs.values()) for (var imported : pack.imports()) {
            var names = aliases(pack.imports());
            for (String name : deal.classes().keySet()) {
                String qualified = imported.alias() + "." + name;
                if (localType(qualified, names, dealFile, deal, imported.span().file()).equals(name)) typeNames.put(qualified, name);
            }
        }
        for (UiModel.Import imported : viewModule.imports()) {
            if (!packs.containsKey(imported.specifier())) for (String name : deal.classes().keySet()) {
                String qualified = imported.alias() + "." + name;
                if (localType(qualified, aliases, dealFile, deal, viewFile).equals(name)) typeNames.put(qualified, name);
            }
        }
        UiModel.View root = null;
        Map<String, UiModel.View> views = new LinkedHashMap<>();
        for (UiModel.View view : viewModule.views()) {
            requireSingleRoot(view.nodes(), view.span());
            UiModel.View first = views.putIfAbsent(view.name(), view);
            if (first != null) {
                var original = first.span();
                String file = original.file().toString();
                var range = UiDiagnosticJson.range(file, consumedSources.get(file), original.line(), original.column(),
                        original.endLine(), original.endColumn());
                var duplicate = view.span();
                throw new UiDiagnostic("UI2001", "Duplicate view '" + view.name() + "'", duplicate.file(),
                        duplicate.line(), duplicate.column(), duplicate.endLine(), duplicate.endColumn(), "", "",
                        List.of(new deal.diagnostics.DiagnosticNote("First declaration of view '" + view.name() + "'", range)));
            }
            if (view.root()) {
                if (!view.exported() || root != null) error("UI2002", "Exactly one exported @ui-root view is required", view.span());
                root = view;
            }
        }
        if (root == null) throw new UiDiagnostic("UI2002", "Exactly one exported @ui-root view is required", viewFile, 1, 1);
        if (root.parameters().size() != 1) error("UI2003", "Root view requires one state parameter", root.span());
        UiModel.TypeRef rootType = root.parameters().get(0).type();
        if (rootType.array() || rootType.nullish())
            throw mismatch("UI2004", "Root state parameter requires a nonnullable nominal class", root.span(),
                    rootType.name(), typeText(rootType));
        String stateType = localType(rootType.name(), aliases, dealFile, deal, viewFile);
        UiModel.DealClass state = deal.classes().get(stateType);
        if (state == null) error("UI2004", "Unknown root state class '" + stateType + "'", root.span());
        if (!state.exported()) error("UI2004", "Root state class must be exported", root.span());
        Set<String> packSpecifiers=Set.copyOf(packs.keySet());
        for (var view : views.values()) for (var parameter : view.parameters()) UiTypes.rename(parameter.type().name(), name -> {
            if(name.contains(".")) {
                String alias=name.substring(0,name.indexOf('.'));
                if(aliases.containsKey(alias) && !packSpecifiers.contains(aliases.get(alias))
                        && annotations.select(viewFile,Map.of(alias,aliases.get(alias)),name).missingExport())
                    error("UI2004","View annotation names a non-exported class '"+name+"'",view.span());
            }
            return name;
        });

        Map<String, UiModel.Component> components = new LinkedHashMap<>();
        Map<String, UiModel.PackClass> packClasses = new LinkedHashMap<>();
        Map<String, UiModel.Token> tokens = new LinkedHashMap<>();
        for (UiModel.Import imported : viewModule.imports()) {
            UiModel.PackModule pack = packs.get(imported.specifier());
            if (pack == null) continue;
            pack.components().forEach((name, value) -> components.put(imported.alias() + "." + name, value));
            pack.classes().forEach((name, value) -> packClasses.put(imported.alias() + "." + name,
                    new UiModel.PackClass(value.name(), value.fields().stream().map(field -> new UiModel.Field(field.name(),
                            qualifyPackType(field.type(), imported.alias(), pack), field.defaultValue(), field.span(), field.optional())).toList(), value.span())));
            pack.tokens().forEach((name, value) -> tokens.put(imported.alias() + "." + name,
                    new UiModel.Token(value.name(), qualifyPackType(value.type(), imported.alias(), pack), value.value(), value.span())));
        }
        semantics = new UiSemanticContext(checkedSource, dealFile, typeNames, packClasses);
        validatePackTypes(packClasses, tokens, deal);
        validatePack(components, packClasses, tokens);

        Map<String, UiModel.Handler> updates = handlers(deal.handlers(), "ui-update");
        Map<String, UiModel.Handler> effects = handlers(deal.handlers(), "ui-effect");
        Map<String, UiModel.Handler> effectPolicies = handlers(deal.handlers(), "ui-effect-policy");
        Map<String, UiModel.Handler> effectFailures = handlers(deal.handlers(), "ui-effect-failure");
        validateCheckedHandlerStates(updates, effects, stateType);
        Map<String, UiModel.Span> reachableActions = new LinkedHashMap<>();
        Map<String, UiModel.TypeRef> scope = new LinkedHashMap<>();
        scope.put(root.parameters().get(0).name(), new UiModel.TypeRef(stateType, false, false));
        List<UiModel.RenderNode> nodes = lower(root.nodes(), root.name(), scope, views, components, packClasses,
            tokens, deal, aliases, reachableActions, new LinkedHashSet<>());
        // Every emitted view has checked facts, including unreferenced helpers.
        for(var view:views.values()) if(view!=root && view.parameters().stream().noneMatch(p->p.type().name().equals("Action"))) {
            var parameters=new LinkedHashMap<String,UiModel.TypeRef>();
            view.parameters().forEach(p->parameters.put(p.name(),p.type()));
            lower(view.nodes(),view.name(),parameters,views,components,packClasses,tokens,deal,aliases,new LinkedHashMap<>(),new LinkedHashSet<>());
        }
        validateParentContracts(nodes, null, components);
        for (var entry : reachableActions.entrySet()) {
            String action = entry.getKey();
            if (!updates.containsKey(action)) {
                var span = entry.getValue();
                throw new UiDiagnostic("UI2005", "Reachable action '" + action + "' requires exactly one @ui-update",
                        span.file(), span.line(), span.column(), span.endLine(), span.endColumn(), "", "");
            }
        }
        Set<String> completionActions = effectCompletion(actions(effects));
        completionActions.addAll(effectCompletion(actions(effectFailures)));
        List<String> unreachableActions = updates.keySet().stream()
            .filter(action -> !allowUnreachableUpdates
                && !reachableActions.containsKey(action)
                && !completionActions.contains(action))
            .toList();
        if (!unreachableActions.isEmpty()) {
            UiModel.Span span = updates.get(unreachableActions.get(0)).span();
            throw new UiDiagnostic(
                "UI2006",
                "Update actions are unreachable: " + String.join(", ", unreachableActions),
                span.file(), span.line(), span.column(),
                "Bind every listed action to a compatible component event in the checked view graph",
                String.join(", ", unreachableActions)).withRepairArtifact("dealui");
        }
        for (Map.Entry<String, UiModel.Handler> effect : effects.entrySet()) {
            if (!updates.containsKey(effect.getKey())) error("UI2007", "Effect action requires an update", effect.getValue().span());
            if (!updates.containsKey(effect.getValue().returnType())) error("UI2008", "Effect completion action requires an update", effect.getValue().span());
            UiModel.Handler policy = effectPolicies.get(effect.getKey());
            if (policy != null && !handlerResultIs(policy,"EffectCommand")) error("UI2038", "Effect policy must return EffectCommand", policy.span());
            if (policy != null && !handlerStateIs(policy,stateType)) error("UI2045", "Effect policy state must match root state", policy.span());
            UiModel.Handler failure = effectFailures.get(effect.getKey());
            if (failure != null && !updates.containsKey(failure.returnType())) error("UI2039", "Effect failure mapper must return an update action", failure.span());
            if (failure != null && !handlerStateIs(failure,stateType)) error("UI2046", "Effect failure mapper state must match root state", failure.span());
        }
        for (UiModel.Handler policy : effectPolicies.values()) {
            if (!handlerResultIs(policy,"EffectCommand")) error("UI2038", "Effect policy must return EffectCommand", policy.span());
            if (!handlerStateIs(policy,stateType)) error("UI2045", "Effect policy state must match root state", policy.span());
            requireEffectForPolicy(policy, effects);
        }
        for (UiModel.Handler failure : effectFailures.values()) if (!effects.containsKey(failure.actionType())) error("UI2041", "Effect failure mapper requires an effect", failure.span());
        Set<String> usedComponents = new LinkedHashSet<>();
        collectComponents(nodes, usedComponents);
        Map<String, String> capabilities = new LinkedHashMap<>();
        for (String name : usedComponents) {
            UiModel.Component component = components.get(name);
            if (component == null) continue;
            component.contracts().stream().filter(UiModel.Capability.class::isInstance)
                .map(UiModel.Capability.class::cast).findFirst()
                .ifPresent(capability -> capabilities.put(name, capability.name()));
        }
        Map<String, String> packVersions = new LinkedHashMap<>();
        Map<String, String> packDigests = new LinkedHashMap<>();
        packs.forEach((specifier, pack) -> {
            packVersions.put(specifier, pack.version());
            packDigests.put(specifier, pack.digest());
        });
        requireInitializer(deal, stateType);
        UiModel.CheckedMetadata metadata = new UiModel.CheckedMetadata(stateType,
            reachableActions.keySet().stream().sorted().toList(), completionActions.stream().sorted().toList(),
            usedComponents.stream().sorted().toList(), capabilities, packVersions, packDigests);
        return new UiModel.CheckedProgram(viewFile, dealFile, root.name(), stateType, views, components,
            packClasses, tokens, deal, nodes, updates, effects, effectPolicies, effectFailures, metadata, semantics);
    }

    private Set<String> effectCompletion(Map<String, UiModel.Handler> effects) {
        Set<String> result = new LinkedHashSet<>();
        effects.values().forEach(handler -> result.add(handler.returnType()));
        return result;
    }

    private void collectComponents(List<UiModel.RenderNode> nodes, Set<String> result) {
        for (UiModel.RenderNode node : nodes) {
            if (node instanceof UiModel.RenderCall call) {
                result.add(call.name());
                collectComponents(call.children(), result);
            } else if (node instanceof UiModel.RenderWhen when) {
                collectComponents(when.thenNodes(), result);
                collectComponents(when.elseNodes(), result);
            } else if (node instanceof UiModel.RenderForEach each) {
                collectComponents(each.children(), result);
            } else if (node instanceof UiModel.RenderScope scope) {
                collectComponents(scope.children(), result);
            }
        }
    }

    private Map<String, UiModel.Handler> actions(Map<String, UiModel.Handler> handlers) { return handlers; }

    private List<UiModel.RenderNode> lower(List<UiModel.Node> source, String identity,
                                            Map<String, UiModel.TypeRef> scope, Map<String, UiModel.View> views,
                                            Map<String, UiModel.Component> components,
                                            Map<String, UiModel.PackClass> packClasses, Map<String, UiModel.Token> tokens,
                                            UiModel.DealModule deal, Map<String, String> aliases,
                                            Map<String, UiModel.Span> actions, Set<String> viewStack) {
        List<UiModel.RenderNode> result = new ArrayList<>();
        int index = 0;
        for (UiModel.Node node : source) {
            String nodeIdentity = identity + "/" + index++;
            try {
            if (node instanceof UiModel.Call call) {
                UiModel.View view = views.get(call.name());
                if (view != null && !components.containsKey(call.name())) {
                    if (!call.children().isEmpty()) error("UI2010", "View calls reject children", call.span());
                    exactArguments(call.arguments(), view.parameters().stream().map(UiModel.Parameter::name).toList(), call.span());
                    if (!viewStack.add(view.name())) error("UI2011", "Recursive view call '" + view.name() + "'", call.span());
                    if (view.parameters().stream().anyMatch(parameter -> parameter.type().name().equals("Action"))) {
                        Map<String, UiModel.TypeRef> declaredScope = new LinkedHashMap<>();
                        for (var parameter : view.parameters()) {
                            if (parameter.type().name().equals("Action") && (parameter.type().array() || parameter.type().nullish()))
                                error("UI2031", "Forwarded Action parameters must be scalar and nonnullable", view.span());
                            declaredScope.put(parameter.name(), parameter.type());
                            if (!parameter.type().name().equals("Action"))
                                checkAssignable(type(call.arguments().get(parameter.name()), scope, deal, packClasses, tokens, aliases, actions, null), parameter.type(), call.span());
                        }
                        // Validate the body against its declaration before specializing event payloads.
                        lower(view.nodes(), nodeIdentity + "/" + view.name(), declaredScope, views, components,
                                packClasses, tokens, deal, aliases, new LinkedHashMap<>(), new LinkedHashSet<>(viewStack));
                        result.addAll(lower(UiViewBindings.bind(view.nodes(), call.arguments()), nodeIdentity + "/" + view.name(), scope, views, components,
                                packClasses, tokens, deal, aliases, actions, viewStack));
                        viewStack.remove(view.name());
                        continue;
                    }
                    Map<String, UiModel.TypeRef> nested = new LinkedHashMap<>();
                    Map<String, UiModel.Expr> bindings = new LinkedHashMap<>();
                    for (UiModel.Parameter parameter : view.parameters()) {
                        UiModel.Expr argument = call.arguments().get(parameter.name());
                        checkAssignable(type(argument, scope, deal, packClasses, tokens, aliases, actions, null), parameter.type(), call.span());
                        nested.put(parameter.name(), parameter.type());
                        bindings.put(parameter.name(), argument);
                    }
                    result.add(new UiModel.RenderScope(bindings, lower(view.nodes(), nodeIdentity + "/" + view.name(), nested, views, components,
                        packClasses, tokens, deal, aliases, actions, viewStack)));
                    viewStack.remove(view.name());
                    continue;
                }
                UiModel.Component component = components.get(call.name());
                if (component == null) error("UI2012", "Unknown component or view '" + call.name() + "'", call.span());
                UiModel.PackClass props = findPackClass(component.propsType(), call.name(), packClasses);
                var propertyErrors = exactProps(call.arguments(), props, call.span());
                if (!propertyErrors.isEmpty()) {
                    if (collectedDiagnostics == null) throw propertyErrors.getFirst();
                    propertyErrors.forEach(diagnostic -> collectedDiagnostics.add(diagnostic.atNode(call)));
                    continue;
                }
                Map<String, UiModel.Event> events = new LinkedHashMap<>();
                boolean children = false;
                for (UiModel.Contract contract : component.contracts()) {
                    if (contract instanceof UiModel.Children childPolicy) {
                        children = true;
                        if (childPolicy.required() && call.children().isEmpty()) error("UI2013", "Component requires children", call.span());
                    }
                    if (contract instanceof UiModel.Event event) {
                        events.put(event.prop(), event);
                        UiModel.Field eventField = props.fields().stream().filter(field -> field.name().equals(event.prop())).findFirst().orElseThrow();
                        if (!eventField.type().name().equals("Action")) error("UI2013", "Event prop must have Action type", call.span());
                    }
                    if (contract instanceof UiModel.Accessibility accessibility && call.arguments().containsKey(accessibility.prop())) requireType(type(call.arguments().get(accessibility.prop()), scope, deal, packClasses, tokens, aliases, actions, null), "string", call.span());
                    if (contract instanceof UiModel.TokenProp tokenProp && call.arguments().containsKey(tokenProp.prop()) && !(call.arguments().get(tokenProp.prop()) instanceof UiModel.PathExpr path && tokens.containsKey(String.join(".", path.parts())))) {
                        String tokenType = props.fields().stream().filter(f -> f.name().equals(tokenProp.prop())).findFirst().orElseThrow().type().name();
                        String available = String.join(", ", tokens.entrySet().stream().filter(e -> e.getValue().type().name().equals(tokenType))
                                .map(Map.Entry::getKey).sorted().toList());
                        error("UI2013", "Token property '" + call.name() + "." + tokenProp.prop()
                                + "' requires a " + tokenType + " token reference, not quoted text. Available references: " + available,
                                call.arguments().get(tokenProp.prop()).span());
                    }
                }
                if (!children && !call.children().isEmpty()) error("UI2013", "Component rejects children", call.span());
                for (Map.Entry<String, UiModel.Expr> argument : call.arguments().entrySet()) {
                    UiModel.Field field = props.fields().stream().filter(value -> value.name().equals(argument.getKey())).findFirst().orElseThrow();
                    UiModel.Event event = events.get(argument.getKey());
                    if (field.type().name().equals("Action") && event == null)
                        throw mismatch("UI2013", "Action prop '" + call.name() + "." + argument.getKey()
                                        + "' requires an event clause in the pack", argument.getValue().span(),
                                "event " + argument.getKey(), "no event declaration");
                    checkAssignable(type(argument.getValue(), scope, deal, packClasses, tokens, aliases, actions, event), field.type(), argument.getValue().span());
                    if (event != null && event.payload() != null
                            && hasHostCapability(component)
                            && argument.getValue() instanceof UiModel.Action action
                            && !action.fields().isEmpty()
                            && action.fields().values().stream().noneMatch(this::containsPayload)) {
                        throw new UiDiagnostic(
                                "UI2052", "Host event action fields must consume the event payload",
                                action.span().file(), action.span().line(), action.span().column(),
                                "At least one action field derived from payload or payload.<field>",
                                "Host payload ignored by constant or state-only action fields");
                    }
                }
                List<UiModel.RenderNode> loweredChildren = lower(call.children(), nodeIdentity, scope, views,
                    components, packClasses, tokens, deal, aliases, actions, viewStack);
                UiModel.Children childPolicy = component.contracts().stream()
                    .filter(UiModel.Children.class::isInstance)
                    .map(UiModel.Children.class::cast)
                    .findFirst()
                    .orElse(null);
                if (childPolicy != null && childPolicy.typed()) {
                    Set<String> expected = childTypes(childPolicy, call.name());
                    validateTypedChildren(loweredChildren, expected, components, call.span());
                }
                result.add(new UiModel.RenderCall(call.name(), call.arguments(), loweredChildren,
                    nodeIdentity, call.span()));
            } else if (node instanceof UiModel.When when) {
                requireType(type(when.condition(), scope, deal, packClasses, tokens, aliases, actions, null), "boolean", when.condition().span());
                result.add(new UiModel.RenderWhen(when.condition(),
                    lower(when.thenNodes(), nodeIdentity + "/then", semantics.branch(when.condition(), true, scope, tokens), views, components, packClasses, tokens, deal, aliases, actions, viewStack),
                    lower(when.elseNodes(), nodeIdentity + "/else", semantics.branch(when.condition(), false, scope, tokens), views, components, packClasses, tokens, deal, aliases, actions, viewStack),
                    nodeIdentity, when.span()));
            } else {
                UiModel.ForEach each = (UiModel.ForEach) node;
                UiModel.TypeRef array = type(each.source(), scope, deal, packClasses, tokens, aliases, actions, null);
                if (array.nullish() || !array.array() || !sameElementType(array.elementType(), each.item().type())
                        || !array.elementType().readonlyLayers().equals(each.item().type().readonlyLayers()))
                    throw mismatch("UI2014", "ForEach requires an exact nonnullable item array", each.source().span(),
                            typeText(each.item().type().arrayOf(false)), typeText(array));
                Map<String, UiModel.TypeRef> nested = UiSemanticContext.shadow(scope, each.item().name(), each.item().type());
                UiModel.TypeRef key = type(each.key(), nested, deal, packClasses, tokens, aliases, actions, null);
                if (key.nullish() || key.array() || !key.name().equals("number") && !key.name().equals("string")) {
                    throw new UiDiagnostic(
                            "UI2015", "ForEach key must be a stable number or string item field",
                            each.key().span().file(), each.key().span().line(), each.key().span().column(),
                            "stable number|string item field", key.name());
                }
                if (!each.key().parts().get(0).equals(each.item().name())) error("UI2016", "ForEach key must be item-rooted", each.key().span());
                result.add(new UiModel.RenderForEach(each.source(), each.item(), each.key(),
                    lower(each.children(), nodeIdentity + "/item", nested, views, components, packClasses, tokens, deal, aliases, actions, viewStack),
                    nodeIdentity, each.span()));
            }
            } catch (UiDiagnostic diagnostic) {
                if (collectedDiagnostics == null) throw diagnostic.atNode(node);
                collectedDiagnostics.add(diagnostic.atNode(node).withSources(consumedSources));
            }
        }
        return List.copyOf(result);
    }

    private boolean hasHostCapability(UiModel.Component component) {
        return component.contracts().stream()
                .filter(UiModel.Capability.class::isInstance)
                .map(UiModel.Capability.class::cast)
                .map(UiModel.Capability::name)
                .anyMatch(value -> value.startsWith("host."));
    }

    private boolean containsPayload(UiModel.Expr expression) {
        if (expression instanceof UiModel.PathExpr path) {
            return !path.parts().isEmpty() && path.parts().get(0).equals("payload");
        }
        if (expression instanceof UiModel.Has has) return containsPayload(has.path());
        if (expression instanceof UiModel.Unary unary) return containsPayload(unary.operand());
        if (expression instanceof UiModel.Binary binary) {
            return containsPayload(binary.left()) || containsPayload(binary.right());
        }
        return false;
    }

    private UiModel.TypeRef type(UiModel.Expr expression, Map<String, UiModel.TypeRef> scope,
                                 UiModel.DealModule deal, Map<String, UiModel.PackClass> packClasses,
                                 Map<String, UiModel.Token> tokens,
                                 Map<String, String> aliases, Map<String, UiModel.Span> actions, UiModel.Event event) {
        if (expression instanceof UiModel.Literal) return semantics.type(expression, scope, tokens);
        if (expression instanceof UiModel.PathExpr path) return pathType(path, scope, deal, packClasses, tokens);
        if (expression instanceof UiModel.Has has && has.path().parts().size() > 1)
            pathType(has.path(), scope, deal, packClasses, tokens);
        if (expression instanceof UiModel.Action action) {
            String name = typeNames.getOrDefault(action.name(), action.name());
            UiModel.DealClass declaration = deal.classes().get(name);
            if (declaration == null || !declaration.exported()) error("UI2018", "Unknown or non-exported nominal action '" + name + "'", action.span());
            Map<String, UiModel.TypeRef> actionScope = new LinkedHashMap<>(scope);
            if (event != null && event.payload() != null) actionScope.put("payload", event.payload());
            // Retain declarative path/admission restrictions and recorded expression facts;
            // only the contextual construction decides field presence and compatibility.
            for(var value:action.fields().values())type(value,actionScope,deal,packClasses,tokens,aliases,actions,null);
            validateActionConstruction(action, name, actionScope, tokens);
            actions.putIfAbsent(name, action.span());
            return primitive("Action");
        }
        return semantics.type(expression, scope, tokens);
    }

    private UiModel.TypeRef pathType(UiModel.PathExpr path, Map<String, UiModel.TypeRef> scope,
                                     UiModel.DealModule deal, Map<String, UiModel.PackClass> packClasses,
                                     Map<String, UiModel.Token> tokens) {
        String joined = String.join(".", path.parts());
        UiModel.Token token = tokens.get(joined);
        if (token != null) return semantics.type(path, scope, tokens);
        UiModel.TypeRef current = scope.get(path.parts().get(0));
        if (current == null) throw new UiDiagnostic("UI2021", "Unknown path root '" + path.parts().get(0)
                + "'. Only bindings visible in this lexical scope may be used.", path.span().file(), path.span().line(), path.span().column(),
                scope.entrySet().stream().sorted(Map.Entry.comparingByKey())
                        .map(e -> e.getKey() + ": " + e.getValue().name()).collect(java.util.stream.Collectors.joining(", ")),
                path.parts().get(0));
        for (int i = 1; i < path.parts().size(); i++) {
            String fieldName = path.parts().get(i);
            if (current.nullish()) {
                String receiver = String.join(".", path.parts().subList(0, i));
                String nullish = current.optional() && current.undefined() ? "null or undefined"
                        : current.optional() || current.name().equals("null") && !current.array() ? "null" : "undefined";
                var nonnull = current.withOptional(false).withUndefined(false);
                throw mismatch("UI2022", "Path receiver '" + receiver + "' may be " + nullish
                                + "; guard it or prepare a nonnullable field in DEAL", path.span(),
                        nonnull.nullish() ? "nonnullable receiver" : typeText(nonnull), typeText(current));
            }
            if (current.array()) {
                if (fieldName.equals("length")) { current = primitive("number"); continue; }
                throw new UiDiagnostic("UI2023", "Arrays expose only length in view paths; use ForEach for elements",
                        path.span().file(), path.span().line(), path.span().column(), "array length or ForEach collection path", joined);
            }
            if (List.of("number", "boolean", "null", "undefined").contains(current.name()))
                error("UI2023", "Path traverses a value that has no declared fields", path.span());
            current = semantics.type(new UiModel.PathExpr(path.parts().subList(0, i + 1), path.span()), scope, tokens);

        }
        return semantics.type(path, scope, tokens);
    }

    private void validatePackTypes(Map<String, UiModel.PackClass> classes, Map<String, UiModel.Token> tokens, UiModel.DealModule deal) {
        for (var entry : classes.entrySet()) for (var field : entry.getValue().fields())
            validateDataType(field.type(), field.span(), classes, deal);
        for (var token : tokens.values()) validateDataType(token.type(), token.span(), classes, deal);
    }
    private void validateDataType(UiModel.TypeRef type, UiModel.Span span, Map<String, UiModel.PackClass> classes, UiModel.DealModule deal) {
        String name = type.name();
        if (name.equals("Action")) return;
        try { semantics.core(type); }
        catch (IllegalArgumentException failure) { error("UI2025", failure.getMessage(), span); }
    }

    private void validatePack(Map<String, UiModel.Component> components, Map<String, UiModel.PackClass> classes,
                              Map<String, UiModel.Token> tokens) {
        for (Map.Entry<String, UiModel.Component> entry : components.entrySet()) {
            UiModel.PackClass props = findPackClass(entry.getValue().propsType(), entry.getKey(), classes);
            Set<String> fields = new LinkedHashSet<>();
            props.fields().forEach(field -> fields.add(field.name()));
            for (UiModel.Contract contract : entry.getValue().contracts()) {
                String prop = contract instanceof UiModel.Event value ? value.prop()
                    : contract instanceof UiModel.Accessibility value ? value.prop()
                    : contract instanceof UiModel.TokenProp value ? value.prop() : null;
                if (prop != null && !fields.contains(prop)) error("UI2025", "Contract references unknown prop '" + prop + "'", entry.getValue().span());
                if (contract instanceof UiModel.Event event) {
                    UiModel.Field field = props.fields().stream().filter(value -> value.name().equals(event.prop())).findFirst().orElseThrow();
                    if (!field.type().name().equals("Action")) error("UI2025", "Event prop must have Action type", entry.getValue().span());
                }
                if (contract instanceof UiModel.Children children && children.typed()) {
                    for (String expected : childTypes(children, entry.getKey())) {
                        if (!components.containsKey(expected)) error("UI2047", "Typed children reference unknown component '" + expected + "'", entry.getValue().span());
                    }
                }
                if (contract instanceof UiModel.Parent parent) {
                    for (String expected : componentTypes(parent.componentType(), entry.getKey())) {
                        if (!components.containsKey(expected)) error("UI2047", "Parent contract references unknown component '" + expected + "'", entry.getValue().span());
                    }
                }
            }
        }
        for (var entry : classes.entrySet()) for (UiModel.Field field : entry.getValue().fields()) {
            if (field.defaultValue() != null) validateDefault(field.defaultValue(), field.type(), prefix(entry.getKey()), classes, tokens);
        }
        for (var entry : tokens.entrySet()) validateToken(entry.getKey(), tokens, classes, new LinkedHashSet<>(), new LinkedHashSet<>());
    }

    private void validateToken(String name, Map<String, UiModel.Token> tokens, Map<String, UiModel.PackClass> classes, Set<String> active, Set<String> done) {
        if (done.contains(name)) return;
        var token = tokens.get(name);
        if (!active.add(name)) error("UI2026", "Cyclic token initializer '" + name + "'", token.span());
        if (token.value() == null) error("UI2026", "Token requires a host value", token.span());
        validateTokenReferences(token.value(), prefix(name), tokens, classes, active, done);
        validateDefault(token.value(), token.type(), prefix(name), classes, tokens);
        active.remove(name); done.add(name);
    }
    private void validateTokenReferences(UiModel.Expr value, String namespace, Map<String, UiModel.Token> tokens, Map<String, UiModel.PackClass> classes, Set<String> active, Set<String> done) {
        if (value instanceof UiModel.PathExpr path) {
            String name = String.join(".", path.parts());
            if (!tokens.containsKey(name)) name = namespace + name;
            if (!tokens.containsKey(name)) error("UI2026", "Unknown token initializer", value.span());
            validateToken(name, tokens, classes, active, done);
        } else if (value instanceof UiModel.Literal literal && literal.value() instanceof Map<?, ?> fields)
            fields.values().forEach(v -> validateTokenReferences((UiModel.Expr)v, namespace, tokens, classes, active, done));
        else if (value instanceof UiModel.Literal literal && literal.value() instanceof List<?> items)
            items.forEach(v -> validateTokenReferences((UiModel.Expr)v, namespace, tokens, classes, active, done));
    }

    private void validateDefault(UiModel.Expr value, UiModel.TypeRef expected, String namespace,
                                 Map<String, UiModel.PackClass> classes, Map<String, UiModel.Token> tokens) {
        validateCheckedDefault(value, expected, namespace, tokens);
    }

    private UiModel.PackClass findPackClass(String name, String component, Map<String, UiModel.PackClass> classes) {
        UiModel.PackClass result = classes.get(name.contains(".") ? name : prefix(component) + name);
        if (result == null) throw new UiDiagnostic("UI2027", "Unknown prop class '" + name + "'", Path.of("<pack>"), 1, 1);
        return result;
    }

    private String qualifyComponent(String name, String parent) {
        return name.contains(".") ? name : prefix(parent) + name;
    }

    private Set<String> childTypes(UiModel.Children policy, String parent) {
        return componentTypes(policy.componentType(), parent);
    }

    private Set<String> componentTypes(String specification, String relativeTo) {
        Set<String> result = new LinkedHashSet<>();
        for (String name : specification.split("\\|")) {
            result.add(qualifyComponent(name, relativeTo));
        }
        return result;
    }

    private void validateParentContracts(
            List<UiModel.RenderNode> nodes,
            String parent,
            Map<String, UiModel.Component> components) {
        for (UiModel.RenderNode node : nodes) {
            if (node instanceof UiModel.RenderCall call) {
                UiModel.Component component = components.get(call.name());
                if (component != null) {
                    UiModel.Parent policy = component.contracts().stream()
                            .filter(UiModel.Parent.class::isInstance)
                            .map(UiModel.Parent.class::cast)
                            .findFirst().orElse(null);
                    if (policy != null) {
                        Set<String> expected = componentTypes(policy.componentType(), call.name());
                        if (parent == null || !expected.contains(parent)) {
                            throw new UiDiagnostic("UI2049", "Component is outside its compiler-declared parent contract",
                                    call.span().file(), call.span().line(), call.span().column(),
                                    String.join(" | ", expected), parent == null ? "root" : parent);
                        }
                    }
                }
                validateParentContracts(call.children(), call.name(), components);
            } else if (node instanceof UiModel.RenderWhen when) {
                validateParentContracts(when.thenNodes(), parent, components);
                validateParentContracts(when.elseNodes(), parent, components);
            } else if (node instanceof UiModel.RenderForEach each) {
                validateParentContracts(each.children(), parent, components);
            } else if (node instanceof UiModel.RenderScope scope) {
                validateParentContracts(scope.children(), parent, components);
            }
        }
    }

    private void validateTypedChildren(List<UiModel.RenderNode> nodes, Set<String> expected,
                                       Map<String, UiModel.Component> components, UiModel.Span parentSpan) {
        for (String component : expected) {
            if (!components.containsKey(component)) error("UI2047", "Unknown typed child component '" + component + "'", parentSpan);
        }
        String expectedDescription = String.join(" | ", expected);
        for (UiModel.RenderNode node : nodes) {
            if (node instanceof UiModel.RenderCall call) {
                if (!expected.contains(call.name())) throw new UiDiagnostic(
                        "UI2048", "Child violates the compiler-declared typed-child contract",
                        call.span().file(), call.span().line(), call.span().column(),
                        expectedDescription, call.name());
            } else if (node instanceof UiModel.RenderWhen when) {
                validateTypedChildren(when.thenNodes(), expected, components, parentSpan);
                validateTypedChildren(when.elseNodes(), expected, components, parentSpan);
            } else if (node instanceof UiModel.RenderForEach each) {
                validateTypedChildren(each.children(), expected, components, parentSpan);
            } else if (node instanceof UiModel.RenderScope scope) {
                validateTypedChildren(scope.children(), expected, components, parentSpan);
            }
        }
    }

    private List<UiDiagnostic> exactProps(Map<String, UiModel.Expr> values, UiModel.PackClass props, UiModel.Span span) {
        var diagnostics = new ArrayList<UiDiagnostic>();
        Set<String> known = new LinkedHashSet<>();
        for (UiModel.Field field : props.fields()) {
            known.add(field.name());
            if (!field.optional() && field.defaultValue() == null && !values.containsKey(field.name()))
                diagnostics.add(new UiDiagnostic("UI2028", "Missing required prop '" + field.name() + "'", span.file(), span.line(), span.column(),
                        field.name() + ": " + field.type().name() + (field.type().array() ? "[]" : ""), "absent"));
        }
        for (String name : values.keySet()) if (!known.contains(name)) diagnostics.add(new UiDiagnostic("UI2029", "Unknown prop '" + name + "'",
                span.file(), span.line(), span.column(), known.stream().sorted().collect(java.util.stream.Collectors.joining(", ")), name));
        return List.copyOf(diagnostics);
    }

    private void exactArguments(Map<String, ?> values, List<String> names, UiModel.Span span) {
        if (!values.keySet().equals(new LinkedHashSet<>(names))) error("UI2030", "Arguments must exactly match declared names", span);
    }

    private void checkAssignable(UiModel.TypeRef actual, UiModel.TypeRef expected, UiModel.Span span) {
        if (!assignable(actual, expected))
            throw mismatch("UI2031", "Property type mismatch", span, typeText(expected), typeText(actual));
    }
    private boolean sameElementType(UiModel.TypeRef actual, UiModel.TypeRef expected) {
        return deal.types.Types.equals(semantics.core(actual), semantics.core(expected));
    }
    private boolean assignable(UiModel.TypeRef actual, UiModel.TypeRef expected) {
        return deal.types.Types.isAssignable(semantics.core(actual), semantics.core(expected));
    }
    private static String typeText(UiModel.TypeRef type) { return type.sourceType(type.name()); }
    private static UiDiagnostic mismatch(String code, String message, UiModel.Span span, String expected, String actual) {
        return new UiDiagnostic(code, message + ": expected " + expected + ", got " + actual,
                span.file(), span.line(), span.column(), span.endLine(), span.endColumn(), expected, actual);
    }
    private void requireType(UiModel.TypeRef actual, String expected, UiModel.Span span) {
        if (!actual.name().equals(expected) || actual.array() || actual.nullish())
            throw mismatch("UI2032", "Operand requires a nonnullable " + expected + " (no implicit coercion)", span, expected, typeText(actual));
    }
    private UiModel.TypeRef primitive(String name) { return new UiModel.TypeRef(name, false, false); }
    private Type.Func functionSignature(String name) {
        String module=applicationFile.toAbsolutePath().normalize().toString();
        return UiCheckedSource.functionSignature(checkedSource.modules().get(module),name);
    }
    /** DEAL-only transactions know the initializer's nominal carrier, but not the view's root. */
    void requireInitializer(UiModel.DealModule deal, String rootState) {
        var initial = deal.functions().get("initialState");
        var signature = initial == null ? null : functionSignature("initialState");
        String carrier = rootState;
        if (carrier == null && signature != null && signature.returnType() instanceof Type.Class cls)
            carrier = cls.name();
        Type expected = carrier == null ? Type.Error.INSTANCE : UiCheckedSource.localClass(checkedSource, applicationFile, carrier);
        var state = carrier == null ? null : deal.classes().get(carrier);
        if (initial != null && initial.exported() && !signature.isAsync() && signature.paramTypes().isEmpty()
                && state != null && state.exported() && expected instanceof Type.Class
                && Types.equals(signature.returnType(), expected)) return;
        var span = initial == null ? new UiModel.Span(applicationFile, 1, 1, 1, 1) : initial.span();
        String required = "export function initialState(): " + (rootState == null ? "<exported application state class>" : rootState);
        String actual = initial == null ? "missing initialState" : (initial.exported() ? "exported " : "private ")
                + CanonicalTypeText.render(signature)
                + (signature.returnType() instanceof Type.Class cls && cls.providerModule() != null ? " from " + cls.providerModule() : "");
        throw mismatch("UI2062", "Invalid application initializer", span, required, actual).withRepairArtifact("deal");
    }
    private String checkedHandlerState(FunctionDeclaration function) { return handlerSpelling(functionSignature(function.name()).paramTypes().get(0)); }
    private String checkedHandlerAction(FunctionDeclaration function) { return handlerSpelling(functionSignature(function.name()).paramTypes().get(1)); }
    private String checkedHandlerResult(FunctionDeclaration function) { return handlerSpelling(functionSignature(function.name()).returnType()); }
    private String handlerSpelling(Type type) {
        for(var entry:handlerTypeKeys.entrySet())if(Types.equals(entry.getValue(),type))return entry.getKey();
        if(type instanceof Type.Class) {
            for(var statement:checkedSource.modules().get(applicationFile.toAbsolutePath().normalize().toString()).ast().statements()) {
                var declaration=statement instanceof ExportDeclaration exported?exported.declaration():statement;
                if(declaration instanceof ClassDeclaration local && Types.equals(type,UiCheckedSource.localClass(checkedSource,applicationFile,local.name()))) {
                    handlerTypeKeys.put(local.name(),type);return local.name();
                }
            }
        }
        // A private key for unsupported/non-application carriers, not a nominal identity.
        String key="<handler-type-"+handlerTypeKeys.size()+">";
        handlerTypeKeys.put(key,type);return key;
    }
    private void indexCheckedHandlers(List<UiModel.Handler> source,String kind,Map<String,UiModel.Handler> result) {
        var indexed=new ArrayList<Type>();
        for(var handler:source)if(handler.kind().equals(kind)) {
            Type action=functionSignature(handler.name()).paramTypes().get(1);
            if(indexed.stream().anyMatch(type->Types.equals(type,action)))error("UI2033","Duplicate "+kind+" handler for action '"+handler.actionType()+"'",handler.span());
            indexed.add(action);
            result.put(handler.actionType(),handler);
        }
    }
    private boolean handlerStateIs(UiModel.Handler handler,String state) {
        return Types.equals(functionSignature(handler.name()).paramTypes().get(0),semantics.core(primitive(state)));
    }
    private boolean handlerResultIs(UiModel.Handler handler,String name) {
        Type target=UiCheckedSource.localClass(checkedSource,applicationFile,name);
        return target!=Type.Error.INSTANCE && Types.equals(functionSignature(handler.name()).returnType(),target);
    }
    private void validateCheckedHandlerStates(Map<String,UiModel.Handler> updates,Map<String,UiModel.Handler> effects,String stateType) {
        Type state=semantics.core(primitive(stateType));
        for(var handler:updates.values()) {
            var signature=functionSignature(handler.name());
            if(!Types.equals(signature.paramTypes().get(0),state)||!Types.equals(signature.returnType(),state))error("UI2036","Update input and result must match root state '"+stateType+"'",handler.span());
        }
        for(var handler:effects.values())if(!Types.equals(functionSignature(handler.name()).paramTypes().get(0),state))error("UI2036","Effect state must match root state '"+stateType+"'",handler.span());
    }
    private void validateActionConstruction(UiModel.Action action,String name,Map<String,UiModel.TypeRef> scope,Map<String,UiModel.Token> tokens) {
        semantics.construction(action.fields(),primitive(name),scope,tokens,action.span(),"UI2030");
    }
    private void validateCheckedDefault(UiModel.Expr value,UiModel.TypeRef expected,String namespace,Map<String,UiModel.Token> tokens) {
        semantics.defaultValue(value,expected,namespace,tokens);
    }
    private UiModel.TypeRef qualifyPackType(UiModel.TypeRef type, String alias, UiModel.PackModule pack) {
        return UiNominals.rename(type, name -> pack.classes().containsKey(name) ? alias + "." + name : name);
    }
    private String prefix(String name) { int dot = name.lastIndexOf('.'); return dot < 0 ? "" : name.substring(0, dot + 1); }
    private String simple(String name) { int dot = name.lastIndexOf('.'); return dot < 0 ? name : name.substring(dot + 1); }

    private Map<String, UiModel.Handler> handlers(List<UiModel.Handler> source, String kind) {
        Map<String, UiModel.Handler> result = new LinkedHashMap<>();
        indexCheckedHandlers(source, kind, result);
        return java.util.Collections.unmodifiableMap(result);
    }

    private Map<String, String> aliases(List<UiModel.Import> imports) {
        Map<String, String> result = new LinkedHashMap<>();
        for (UiModel.Import value : imports) result.put(value.alias(), value.specifier());
        return result;
    }

    private String localType(String name, Map<String, String> aliases, Path dealFile, UiModel.DealModule deal, Path importContext) {
        int dot=name.indexOf('.');
        if(dot<0)return name;
        String alias=name.substring(0,dot);
        if(!aliases.containsKey(alias))return name;
        var selected=annotations.select(importContext,Map.of(alias,aliases.get(alias)),name).type();
        if(selected instanceof Type.Class cls && deal.classes().containsKey(cls.name())
                && Types.equals(cls,UiCheckedSource.localClass(checkedSource,dealFile,cls.name())))return cls.name();
        return name;
    }

    private UiModel.DealModule dealModule(ProgramNode program, Path file, String source) {
        Map<String, UiModel.DealClass> classes = new LinkedHashMap<>();
        List<FunctionDeclaration> functions = new ArrayList<>();
        Set<String> exported = new LinkedHashSet<>();
        var directives = new LinkedHashMap<String, String>();
        var outerSpans = new LinkedHashMap<String, UiModel.Span>();
        var comments = ModuleComments.lines(source, file.toString());
        int commentIndex = 0;
        for (StatementNode statement : program.statements()) {
            var outer = statement.span();
            int start = outer.startScalarOffset();
            while (commentIndex < comments.size() && comments.get(commentIndex).end() <= start) commentIndex++;
            boolean isExported = statement instanceof ExportDeclaration;
            StatementNode declaration = isExported ? ((ExportDeclaration) statement).declaration() : statement;
            if (declaration instanceof ClassDeclaration clazz) {
                Map<String, UiModel.Field> fields = new LinkedHashMap<>();
                for (ClassField field : clazz.fields()) fields.put(field.name(), new UiModel.Field(field.name(), type(field.type(), false), null, span(file, field.span().startLine(), field.span().startColumn()), field.optional()));
                classes.put(clazz.name(), new UiModel.DealClass(clazz.name(), fields, isExported));
            } else if (declaration instanceof FunctionDeclaration function) {
                functions.add(function);
                if (isExported) exported.add(function.name());
                outerSpans.put(function.name(), span(file, outer.startLine(), outer.startColumn()));
                if (commentIndex > 0) {
                    var comment = comments.get(commentIndex - 1);
                    if (source.substring(comment.end(), start).isBlank()) {
                        String marker = comment.text().stripTrailing();
                        switch (marker) {
                            case "// @ui-update", "// @ui-effect", "// @ui-effect-policy", "// @ui-effect-failure" ->
                                directives.put(function.name(), marker.substring(4));
                            default -> { }
                        }
                    }
                }
            }
        }
        Map<String, UiModel.DealFunction> functionInfo = new LinkedHashMap<>();
        for (FunctionDeclaration function : functions) {
            List<UiModel.TypeRef> parameters = function.params().stream().map(parameter -> type(parameter.type(), false)).toList();
            functionInfo.put(function.name(), new UiModel.DealFunction(function.name(), parameters, type(function.returnType(), false), exported.contains(function.name()), function.isAsync(), outerSpans.get(function.name())));
        }
        List<UiModel.Handler> handlers = new ArrayList<>();
        for (FunctionDeclaration function : functions) {
            String directive = directives.get(function.name());
            if (directive == null) continue;
            boolean failure = directive.equals("ui-effect-failure");
            int parameters = failure ? 3 : 2;
            if (!exported.contains(function.name()) || function.params().size() != parameters) throw new UiDiagnostic("UI2034", failure ? "Effect failure mapper must be exported with state, action, and message parameters" : "UI handler must be exported with two parameters", file, function.span().startLine(), function.span().startColumn());
            boolean effect = directive.equals("ui-effect");
            boolean policy = directive.equals("ui-effect-policy") || failure;
            if (function.isAsync() != effect) throw new UiDiagnostic("UI2035", effect ? "Effect must be async" : "Update and effect policy must be synchronous", file, function.span().startLine(), function.span().startColumn());
            String state = checkedHandlerState(function);
            String action = checkedHandlerAction(function);
            String returned = checkedHandlerResult(function);
            var signature=functionSignature(function.name());
            if(failure && !Types.equals(signature.paramTypes().get(2),Type.String.INSTANCE))throw new UiDiagnostic("UI2044","Effect failure mapper message parameter must be string",file,function.span().startLine(),function.span().startColumn());
            if(!effect && !policy && !Types.equals(signature.paramTypes().get(0),signature.returnType()))throw new UiDiagnostic("UI2036","Update must return root state",file,function.span().startLine(),function.span().startColumn());
            handlers.add(new UiModel.Handler(function.name(), state, action, returned, directive, directive.equals("ui-effect-policy") && policyMayStart(function.body()), outerSpans.get(function.name())));
        }
        var imports = new LinkedHashMap<String, String>();
        for (StatementNode statement : program.statements()) if (statement instanceof deal.ast.ImportDeclaration i) imports.put(i.alias(), i.modulePath());
        java.util.function.UnaryOperator<String> rename = name -> {
            int dot = name.indexOf('.');
            return dot < 0 || !imports.containsKey(name.substring(0, dot)) ? name
                    : UiNominals.alias(imports.get(name.substring(0, dot)), file) + name.substring(dot);
        };
        var normalized = new LinkedHashMap<String, UiModel.DealClass>();
        classes.forEach((name, clazz) -> {
            var fields = new LinkedHashMap<String, UiModel.Field>();
            clazz.fields().forEach((key, field) -> fields.put(key, new UiModel.Field(key, UiNominals.rename(field.type(), rename), null, field.span(), field.optional())));
            normalized.put(name, new UiModel.DealClass(name, fields, clazz.exported()));
        });
        var importedModules = new LinkedHashMap<String, String>();
        imports.values().forEach(specifier -> importedModules.put(UiNominals.alias(specifier, file), specifier));
        return new UiModel.DealModule(normalized, functionInfo, handlers, file, importedModules);
    }

    void requireEffectsForPolicies(UiModel.DealModule deal) {
        var policies = handlers(deal.handlers(), "ui-effect-policy");
        if (policies.isEmpty()) return;
        var effects = handlers(deal.handlers(), "ui-effect");
        for (var policy : policies.values()) {
            if (!handlerResultIs(policy,"EffectCommand")) error("UI2038", "Effect policy must return EffectCommand", policy.span());
            requireEffectForPolicy(policy, effects);
        }
    }

    private void requireEffectForPolicy(UiModel.Handler policy, Map<String, UiModel.Handler> effects) {
        if (policy.mayStartEffect() && !effects.containsKey(policy.actionType()))
            error("UI2040", "Effect policy may start an effect; declare a matching @ui-effect or return only literal none/cancel commands", policy.span());
    }

    // No flow inference: a policy without an effect must prove every syntactic
    // return non-starting. Nested function bodies have their own returns.
    private static boolean policyMayStart(StatementNode statement) {
        return switch (statement) {
            case ReturnStatement returned -> returned.expr().filter(UiChecker::nonStartingCommand).isEmpty();
            case Block block -> block.statements().stream().anyMatch(UiChecker::policyMayStart);
            case IfStatement conditional -> policyMayStart(conditional.thenBlock()) || conditional.elseBranch().map(branch -> switch (branch) {
                case deal.ast.Either.Left<IfStatement, Block> left -> policyMayStart(left.value());
                case deal.ast.Either.Right<IfStatement, Block> right -> policyMayStart(right.value());
            }).orElse(false);
            case WhileStatement loop -> policyMayStart(loop.body());
            case ForStatement loop -> policyMayStart(loop.body());
            case ForOfStatement loop -> policyMayStart(loop.body());
            case TryStatement guarded -> policyMayStart(guarded.tryBlock()) || policyMayStart(guarded.catchBlock());
            case ClassDeclaration ignored -> false;
            case FunctionDeclaration ignored -> false;
            case deal.ast.VariableDeclaration ignored -> false;
            case deal.ast.ExpressionStatement ignored -> false;
            case deal.ast.ImportDeclaration ignored -> false;
            case ExportDeclaration ignored -> false;
            case deal.ast.DeleteStatement ignored -> false;
            case deal.ast.ThrowStatement ignored -> false;
            case deal.ast.BreakStatement ignored -> false;
            case deal.ast.ContinueStatement ignored -> false;
        };
    }

    private static boolean nonStartingCommand(deal.ast.ExpressionNode expression) {
        if (!(expression instanceof ObjectLiteralExpr object)) return false;
        boolean found = false;
        for (var property : object.properties()) {
            String key = property.staticName();
            if (key == null) return false;
            if (!key.equals("operation")) continue;
            if (found || !(property.value() instanceof LiteralExpr literal
                    && literal.value() instanceof LiteralValue.StringLiteral value
                    && (value.value().equals("none") || value.value().equals("cancel")))) return false;
            found = true;
        }
        return found;
    }

    private UiModel.TypeRef type(TypeNode type, boolean optional) {
        try {
            if (!(type instanceof NamedType named && (named.name().equals("void") || named.name().equals("never")))) UiTypes.validateNullish(type);
            UiModel.TypeRef result = UiTypes.project(type);
            return result.withOptional(optional || result.optional());
        } catch (IllegalArgumentException failure) {
            throw new UiDiagnostic("UI1007", failure.getMessage(), Path.of(type.span().file()), type.span().startLine(), type.span().startColumn());
        }
    }
    private UiModel.Span span(Path file, int line, int column) { return new UiModel.Span(file, line, column); }
    private void requireSingleRoot(List<UiModel.Node> nodes, UiModel.Span span) {
        if (nodes.size() != 1) throw new UiDiagnostic(
                "UI2037", "View must produce exactly one root node",
                span.file(), span.line(), span.column(), "one root node", nodes.size() + " root nodes");
        UiModel.Node root = nodes.get(0);
        if (root instanceof UiModel.ForEach) throw new UiDiagnostic(
                "UI2037", "View root cannot be repeated",
                root.span().file(), root.span().line(), root.span().column(),
                "one non-repeated component root", "ForEach root");
        if (root instanceof UiModel.When when) {
            requireSingleRoot(when.thenNodes(), when.span());
            requireSingleRoot(when.elseNodes(), when.span());
        }
    }

    private void error(String code, String message, UiModel.Span span) { throw new UiDiagnostic(code, message, span.file(), span.line(), span.column()); }

}
