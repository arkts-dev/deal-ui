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
        var origins = new LinkedHashMap<String,Path>();
        var resolver = UiSourceFiles.resolver(file,null);
        collect(file.toAbsolutePath().normalize(), file.toAbsolutePath().normalize().toString(), source, sources, observed, origins, resolver,policy);
        SourceSnapshot snapshot = SourceAnalysis.check(sources, CLOSED);
        // Directory imports are resolved by core's filesystem resolver. Retain the
        // selected physical provider and patch only compiler-issued import tokens
        // before supplied-source checking, which intentionally performs no IO.
        boolean rewritten = false;
        for (var origin : origins.entrySet()) {
            var imports = new LinkedHashMap<BindingRef,String>();
            for (var imported : UiSourceFiles.imports(snapshot,origin.getKey()).entrySet()) {
                if (!imported.getValue().modulePath().startsWith(".")) continue;
                Path target = UiSourceFiles.resolve(resolver,origin.getValue(),imported.getValue());
                String specifier = imported.getValue().modulePath();
                Path direct = origin.getValue().resolveSibling(specifier.endsWith(".deal") ? specifier : specifier+".deal").normalize();
                if (!direct.equals(target)) imports.put(imported.getKey(),UiSourceFiles.relative(origin.getValue(),target));
            }
            if (!imports.isEmpty()) {
                sources.put(origin.getKey(),UiSourceFiles.imports(snapshot,origin.getKey(),imports));
                rewritten = true;
            }
        }
        if (rewritten) snapshot=SourceAnalysis.check(sources,CLOSED);
        if(snapshot.diagnostics().stream().anyMatch(d -> d.code().equals("E3005"))) {
            var diagnostic=snapshot.diagnostics().stream().filter(d -> d.code().equals("E3005")).findFirst().orElseThrow();
            throw new UiDiagnostic("UI1007",diagnostic.message(),file,diagnostic.range().startLine(),diagnostic.range().startColumn());
        }
        if(snapshot.diagnostics().stream().anyMatch(d -> d.severity().equals("error")))
            throw UiDiagnostic.compilerBatch(snapshot.diagnostics(), file, source).withSources(observed);
        return snapshot;
    }
    private static void collect(Path file,String module,String text,Map<String,String> sources,Map<String,String> observed,Map<String,Path> origins,deal.module.SourceModuleResolver resolver,ImportPolicy policy) {
        if(sources.putIfAbsent(module,text)!=null)return;
        origins.put(module,file);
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
                collect(target,key,UiSourceFiles.read(target),sources,observed,origins,resolver,policy);
            }
        }
    }
    /** Resolve UI annotation spelling in a real import context, never by path/name equivalence. */
    record Annotation(Type type,boolean missingExport) {}
    static Annotation annotation(SourceSnapshot base, Path file, Map<String,String> imports, String text) {
        String module=file.toAbsolutePath().normalize().toString();
        SourceSnapshot declarations=base;
        if(!imports.isEmpty()) {
            module=file.toAbsolutePath().normalize()+".ui-annotation.deal";
            var sources=new LinkedHashMap<String,String>();
            base.modules().forEach((key,value)->sources.put(key,value.source()));
            StringBuilder context=new StringBuilder();
            imports.forEach((alias,path)->context.append("import * as ").append(alias).append(" from ")
                .append(UiSemanticContext.quote(path)).append(";\n"));
            sources.put(module,context.toString());
            declarations=SourceAnalysis.check(sources,CLOSED);
        }
        var result=SourceAnalysis.checkFragment(new FragmentInput(file.toString(),text,FragmentKind.TYPE,Optional.empty()),
            new FragmentContext(declarations,module,Map.of(),Map.of()));
        if(result.snapshot().diagnostics().stream().anyMatch(d->d.severity().equals("error")))
            return new Annotation(Type.Error.INSTANCE,result.snapshot().diagnostics().stream().anyMatch(d->d.facts().reason().equals("module.export-missing")));
        Object root=result.snapshot().node(result.root().orElseThrow());
        return new Annotation(result.snapshot().modules().get(module).checks().selections().annotations().getOrDefault(root,Type.Error.INSTANCE),false);
    }
    static Type localClass(SourceSnapshot source, Path file, String name) {
        for(var reference:source.references()) if(reference.kind()==ReferenceKind.DECLARATION && reference.occurrence().module().equals(file.toAbsolutePath().normalize().toString()) && reference.target().isPresent()) {
            var binding=source.binding(reference.target().orElseThrow());
            if(source.node(binding.declaration()) instanceof ClassDeclaration cls && cls.name().equals(name))return binding.type();
        }
        return Type.Error.INSTANCE;
    }
    static void handlers(SourceSnapshot source, String module, List<UiModel.Handler> handlers) {
        var roots = new LinkedHashMap<BindingRef,UiModel.Handler>();
        var parameters = new HashMap<BindingRef,Set<BindingRef>>();
        for (var reference : source.references()) if (reference.kind() == ReferenceKind.DECLARATION && reference.target().isPresent() && reference.occurrence().module().equals(module)) {
            BindingRef binding = reference.target().orElseThrow();
            Object declaration = source.node(source.binding(binding).declaration());
            if (!(declaration instanceof FunctionDeclaration function)) continue;
            var handler = handlers.stream().filter(h -> h.name().equals(function.name())).findFirst().orElse(null);
            if (handler == null) continue;
            roots.put(binding, handler);
            var borrowed = new LinkedHashSet<BindingRef>();
            for (var candidate : source.references()) if (candidate.kind() == ReferenceKind.DECLARATION && candidate.target().isPresent()) {
                Object node = source.node(source.binding(candidate.target().orElseThrow()).declaration());
                if (function.params().stream().limit(2).anyMatch(p -> p == node)) borrowed.add(candidate.target().orElseThrow());
            }
            parameters.put(binding, borrowed);
        }
        if (roots.size()!=handlers.size() || parameters.values().stream().anyMatch(p -> p.size()!=2))
            throw new IllegalStateException("Checked handler declaration/parameter inventory is incomplete");
        EffectAnalysis.summarize(source, roots.keySet()).forEach((root, summary) -> {
            var handler = roots.get(root);
            var borrowed = parameters.get(root);
            boolean writes = summary.writes().stream().anyMatch(p -> !p.steps().isEmpty() && p.root() instanceof HeapRoot.Binding b && borrowed.contains(b.binding()));
            // Returning state or a completion containing borrowed data is permitted;
            // unresolved external escapes remain unverified below.
            var returned = new LinkedHashSet<>(summary.returns());
            boolean changed;
            do { changed=false;
                for(var alias:summary.aliases()) if(returned.stream().anyMatch(r -> contains(r,alias.slot()))) changed|=returned.addAll(alias.targets());
            } while(changed);
            boolean escapes = summary.escapes().stream().anyMatch(p -> p.root() instanceof HeapRoot.Binding b && borrowed.contains(b.binding())
                && reference(source,p) && returned.stream().noneMatch(r -> contains(r,p)));
            if (writes || escapes || !summary.unknowns().isEmpty()) throw new UiDiagnostic(writes ? "UI2050" : "UI2051",
                writes ? "UI handler writes borrowed state or action" : "UI handler '"+handler.name()+"' has an unverified borrowed-value boundary: "+summary.unknowns().stream().map(unknown->unknown.kind()+" at "+(source.node(unknown.at()) instanceof FunctionDeclaration function ? function.name() : SourcePrinter.print(source,unknown.at(),new PrintContext(Map.of(),Map.of())).source())).toList(),
                handler.span().file(), handler.span().line(), handler.span().column());
        });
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
