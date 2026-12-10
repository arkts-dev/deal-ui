package deal.ui;

import deal.amend.*;
import deal.ast.*;
import deal.checker.ModuleResolver;
import deal.checker.Symbol;
import deal.lexer.Lexer;
import deal.parser.Parser;
import deal.types.Type;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Source/IO adapter only: the compiler owns closure checking, selections and effects. */
final class UiCheckedSource {
    private UiCheckedSource() {}
    static final ModuleResolver CLOSED = new ModuleResolver() {
        @Override public Map<String, Type> resolveModule(String path, String from, Set<String> progress) throws ModuleNotFoundException {
            throw new ModuleNotFoundException("No supplied declaration for '" + path + "'");
        }
        @Override public Symbol.ClassSymbol resolveClassSymbol(String name, String path, String from) { return null; }
    };
    interface ImportPolicy { void check(Path importer,ImportDeclaration declaration,Path resolved); }
    static SourceSnapshot check(Path file, String source, Map<String,String> declarations, Map<String,String> observed, ImportPolicy policy) {
        var sources = new LinkedHashMap<String,String>();
        declarations.forEach((name,text) -> {
            String key=name.startsWith(".")?file.toAbsolutePath().normalize().getParent().resolve(name).normalize().toString():name;
            sources.put(key.endsWith(".deal") ? key : key + ".d.deal", text);
        });
        var resolver = UiSourceFiles.resolver(file,null);
        collect(file.toAbsolutePath().normalize(), file.toAbsolutePath().normalize().toString(), source, sources, observed, resolver,policy);
        SourceSnapshot snapshot = SourceAnalysis.check(sources, CLOSED);
        if(snapshot.diagnostics().stream().anyMatch(d -> d.code().equals("E3005"))) {
            var diagnostic=snapshot.diagnostics().stream().filter(d -> d.code().equals("E3005")).findFirst().orElseThrow();
            throw new UiDiagnostic("UI1007",diagnostic.message(),file,diagnostic.range().startLine(),diagnostic.range().startColumn());
        }
        if(snapshot.diagnostics().stream().anyMatch(d -> d.severity().equals("error")))
            throw UiDiagnostic.compilerBatch(snapshot.diagnostics(), file, source).withSources(observed);
        return snapshot;
    }
    private static void collect(Path file,String module,String text,Map<String,String> sources,Map<String,String> observed,deal.module.SourceModuleResolver resolver,ImportPolicy policy) {
        if(sources.putIfAbsent(module,text)!=null)return;
        observed.put(file.toString(),text);
        var parsed=new Parser(new Lexer(text,file.toString()).tokenize().tokens(),file.toString()).parse();
        for(var statement:parsed.program().statements())if(statement instanceof ImportDeclaration imported) {
            policy.check(file,imported,null);
            String supplied=imported.modulePath();
            String resolved=file.resolveSibling(supplied).normalize().toString();
            if(List.of(supplied,supplied+".deal",supplied+".d.deal",resolved,resolved+".deal",resolved+".d.deal").stream().anyMatch(sources::containsKey))continue;
            var resolution=UiSourceFiles.resolution(resolver,file,imported);
            if(resolution instanceof deal.module.SourceModuleResolver.ResolveResult.Resolved found) {
                Path target=Path.of(found.location().normalizedSourcePath());
                policy.check(file,imported,target);
                // Supplied-source checking resolves bare names by their module key, not
                // by the manifest's physical declaration filename. Keep external identities
                // under their authoritative key; a host-0.d.deal path is not a module name.
                String key=imported.modulePath();
                if(key.startsWith("."))key=target.toString();
                if(!key.endsWith(".deal"))key+=target.toString().endsWith(".d.deal")?".d.deal":".deal";
                collect(target,key,UiSourceFiles.read(target),sources,observed,resolver,policy);
            }
        }
    }
    /** One checked import context serves all nominal-name queries for that context. */
    record Annotation(Type type,boolean missingExport) {}
    static final class Annotations {
        private record Context(Path file,Map<String,String> imports) {}
        private final SourceSnapshot base;
        private final Map<Context,Map<String,Symbol>> contexts=new HashMap<>();
        Annotations(SourceSnapshot base) { this.base=base; }
        Annotation select(Path file,Map<String,String> imports,String name) {
            if(imports.isEmpty())return new Annotation(localClass(base,file,name),false);
            var symbols=contexts.computeIfAbsent(new Context(file.toAbsolutePath().normalize(),Map.copyOf(imports)),this::check);
            int dot=name.indexOf('.');
            if(dot<0 || !(symbols.get(name.substring(0,dot)) instanceof Symbol.ModuleSymbol imported))
                return new Annotation(Type.Error.INSTANCE,false);
            Type type=imported.exports().get(name.substring(dot+1));
            return new Annotation(type==null?Type.Error.INSTANCE:type,type==null);
        }
        private Map<String,Symbol> check(Context context) {
            String module=context.file()+".ui-annotation.deal";
            while(base.modules().containsKey(module))module+=".deal";
            StringBuilder text=new StringBuilder();
            context.imports().forEach((alias,path)->text.append("import * as ").append(alias).append(" from ")
                .append(UiSemanticContext.quote(path)).append(";\n"));
            var checked=SourceAnalysis.extend(base,Map.of(module,text.toString()));
            if(checked.diagnostics().stream().anyMatch(d->d.severity().equals("error")))return Map.of();
            return checked.modules().get(module).checks().symbolTable().symbols();
        }
    }
    static Type localClass(SourceSnapshot source, Path file, String name) {
        var unit = source.modules().get(file.toAbsolutePath().normalize().toString());
        if (unit != null && unit.checks().symbolTable().resolveLocal(name) instanceof Symbol.ClassSymbol cls
                && cls.declarationRange() != null)
            return new Type.Class(cls.name(), cls.identity(), cls.modulePath());
        return Type.Error.INSTANCE;
    }

    static Type.Func functionSignature(SourceModule unit, String name) {
        if (unit.checks().symbolTable().resolveLocal(name) instanceof Symbol.FunctionSymbol function
                && function.declaration() != null)
            return function.funcType();
        throw new IllegalStateException("Missing checked function signature: " + name);
    }
    static void handlers(SourceSnapshot source, String module, List<UiModel.Handler> handlers,
                         Map<String,Map<String,EffectAnalysis.ExternalMemory>> externalMemory) {
        var contracts = new LinkedHashMap<BindingRef,EffectAnalysis.ExternalMemory>();
        var roots = new LinkedHashMap<BindingRef,UiModel.Handler>();
        var parameters = new HashMap<BindingRef,Set<BindingRef>>();
        var declarations = new IdentityHashMap<Object,BindingRef>();
        for (var ref : source.references()) if (ref.kind() == ReferenceKind.DECLARATION && ref.target().isPresent())
            declarations.put(source.node(ref.occurrence()), ref.target().orElseThrow());
        var handlersByName = new HashMap<String,UiModel.Handler>();
        handlers.forEach(handler -> handlersByName.put(handler.name(), handler));
        source.modules().forEach((path, checked) -> {
            for (var statement : checked.ast().statements()) {
                var declaration = statement instanceof ExportDeclaration exported ? exported.declaration() : statement;
                if (!(declaration instanceof FunctionDeclaration function)) continue;
                BindingRef binding = declarations.get(function);
                if (!path.equals(module)) {
                    var contract = externalMemory.getOrDefault(path, Map.of()).get(function.name());
                    if (contract != null && function.isExternal()) contracts.put(Objects.requireNonNull(binding), contract);
                    continue;
                }
                var handler = handlersByName.get(function.name());
                if (handler == null) continue;
                roots.put(Objects.requireNonNull(binding), handler);
                var borrowed = new LinkedHashSet<BindingRef>();
                function.params().stream().limit(2).map(declarations::get).filter(Objects::nonNull).forEach(borrowed::add);
                parameters.put(binding, borrowed);
            }
        });
        if (roots.size()!=handlers.size() || parameters.values().stream().anyMatch(p -> p.size()!=2))
            throw new IllegalStateException("Checked handler declaration/parameter inventory is incomplete");
        EffectAnalysis.summarize(source, roots.keySet(), contracts).forEach((root, summary) -> {
            var handler = roots.get(root);
            var borrowed = parameters.get(root);
            boolean writes = summary.writes().stream().anyMatch(p -> !p.steps().isEmpty() && p.root() instanceof HeapRoot.Binding b && borrowed.contains(b.binding()));
            // Returning state or a completion containing borrowed data is permitted;
            // unresolved external escapes remain unverified below.
            var returned = returnedPaths(summary);
            boolean escapes = summary.escapes().stream().anyMatch(p -> p.root() instanceof HeapRoot.Binding b && borrowed.contains(b.binding())
                && reference(source,p) && returned.stream().noneMatch(r -> contains(r,p)));
            if (writes || escapes || !summary.unknowns().isEmpty()) throw new UiDiagnostic(writes ? "UI2050" : "UI2051",
                writes ? "UI handler writes borrowed state or action" : "UI handler '"+handler.name()+"' has an unverified borrowed-value boundary: "+summary.unknowns().stream().map(unknown->unknown.kind()+" at "+(source.node(unknown.at()) instanceof FunctionDeclaration function ? function.name() : SourcePrinter.print(source,unknown.at(),new PrintContext(Map.of(),Map.of())).source())).toList(),
                handler.span().file(), handler.span().line(), handler.span().column());
        });
    }
    static Set<AccessPath> returnedPaths(EffectSummary summary) {
        var aliases = new HashMap<HeapRoot,List<Alias>>();
        for (var alias : summary.aliases())
            aliases.computeIfAbsent(alias.slot().root(), ignored -> new ArrayList<>()).add(alias);
        var returned = new LinkedHashSet<>(summary.returns());
        var pending = new ArrayDeque<>(returned);
        while (!pending.isEmpty()) {
            var path = pending.removeFirst();
            for (var alias : aliases.getOrDefault(path.root(), List.of()))
                if (contains(path,alias.slot()))
                    for (var target : alias.targets()) if (returned.add(target)) pending.addLast(target);
        }
        return returned;
    }
    private static boolean contains(AccessPath parent,AccessPath child) {
        return parent.root().equals(child.root()) && child.steps().size()>=parent.steps().size()
            && child.steps().subList(0,parent.steps().size()).equals(parent.steps());
    }
    private static boolean reference(SourceSnapshot source,AccessPath path) {
        Type type=source.binding(((HeapRoot.Binding)path.root()).binding()).type();
        for(var step:path.steps()) {
            if(type instanceof Type.Nullable nullable)type=nullable.inner();
            if(step instanceof PathStep.Field field)type=source.binding(field.declaration()).type();
            else if(step instanceof PathStep.Element && type instanceof Type.Array array)type=array.element();
            else return true;
        }
        if(type instanceof Type.Nullable nullable)type=nullable.inner();
        return type instanceof Type.Class || type instanceof Type.Array || type instanceof Type.Table || type instanceof Type.Unknown || type instanceof Type.Func;
    }
}
