package deal.ui;

import deal.amend.*;
import deal.ast.*;
import deal.module.SourceModuleResolver;
import deal.project.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Filesystem adapter. DEAL owns candidate search and import-token transformation. */
final class UiSourceFiles {
    private UiSourceFiles() {}
    static SourceModuleResolver resolver(Path entry, Path framework) {
        Path absolute=entry.toAbsolutePath().normalize();
        ProjectContext base;
        if(Files.isRegularFile(absolute)) {
            var located=ProjectLocator.locate(absolute.toString(),null);
            if(located.context()==null)throw new IllegalArgumentException("Cannot locate DEAL source project: "+located);
            base=located.context();
        } else {
            // Supplied unsaved source has no manifest to discover; its parent is
            // the adapter's filesystem acquisition root, not a checked project.
            String parent=absolute.getParent().toString();
            base=new ProjectContext(null,parent,parent,"1.6",List.of(new ConfiguredModuleRoot(".",parent,null)),
                new OutputConfigResolver.OutputRef(OutputConfigResolver.Source.MANIFEST,OutputConfigResolver.Kind.MANIFEST_RELATIVE_PATH,"build/lua",absolute.getParent().resolve("build/lua").toString(),null),
                "luajit",Map.of(),"1.6",new ProjectDeploymentIdentity(absolute.toUri().toString(),AmendWorkspace.digest("")));
        }
        var roots=new ArrayList<>(base.configuredModuleRoots());
        var externals=new LinkedHashMap<>(base.externals());
        if(framework!=null) {
            roots.add(new ConfiguredModuleRoot("framework",framework.toAbsolutePath().normalize().toString(),null));
            Path storage=framework.resolve("ui/host/storage.d.deal");
            if(Files.isRegularFile(storage))externals.put("host/storage",new ExternalEntry("host/storage",new NormalizedDeclarationPath(storage.toAbsolutePath().normalize().toString(),null),null));
        }
        return new SourceModuleResolver(new ProjectContext(base.manifestPath(),base.projectRoot(),base.manifestDirectory(),base.languageVersion(),roots,base.outputPath(),base.backend(),externals,base.stdlibVersion(),base.projectDeploymentIdentity()));
    }
    static Path resolve(SourceModuleResolver resolver,Path importer,ImportDeclaration imported) {
        var result=resolution(resolver,importer,imported);
        if(result instanceof SourceModuleResolver.ResolveResult.Failure failure)
            throw UiDiagnostic.compilerBatch(List.of(failure.diagnostic()),importer,read(importer));
        return Path.of(((SourceModuleResolver.ResolveResult.Resolved)result).location().normalizedSourcePath());
    }
    static SourceModuleResolver.ResolveResult resolution(SourceModuleResolver resolver,Path importer,ImportDeclaration imported) {
        String specifier=imported.modulePath();
        // Explicit UI source filenames use core's exact-file seam; extensionless
        // specifiers use its ordered candidates (including directory indexes).
        if((specifier.startsWith("./")||specifier.startsWith("../"))&&specifier.endsWith(".deal"))
            return resolver.resolveEntryFile(importer.resolveSibling(specifier).normalize().toString(),imported.span());
        return resolver.resolve(importer.toString(),specifier,imported.span());
    }
    static String read(Path path) {
        try{return Files.readString(path);}catch(IOException failure){throw new IllegalArgumentException("Cannot read DEAL source",failure);}
    }
    static String imports(SourceSnapshot snapshot,String module,Map<BindingRef,String> specifiers) {
        var root=snapshot.nodes().keySet().stream().filter(n->n.module().equals(module)&&snapshot.node(n) instanceof ProgramNode).findFirst().orElseThrow();
        return SourcePrinter.print(snapshot,root,new PrintContext(Map.of(),specifiers)).source();
    }
    static Map<BindingRef,ImportDeclaration> imports(SourceSnapshot snapshot,String module) {
        var result=new LinkedHashMap<BindingRef,ImportDeclaration>();
        for(var reference:snapshot.references())if(reference.kind()==ReferenceKind.DECLARATION && reference.occurrence().module().equals(module) && reference.target().isPresent()) {
            var binding=reference.target().orElseThrow();
            Object node=snapshot.node(snapshot.binding(binding).declaration());
            if(node instanceof ImportDeclaration imported)result.put(binding,imported);
        }
        return result;
    }
    static String relative(Path importer,Path target) {
        String value=importer.toAbsolutePath().normalize().getParent().relativize(target.toAbsolutePath().normalize()).toString().replace('\\','/');
        if(value.endsWith(".deal"))value=value.substring(0,value.length()-5);
        return value.startsWith(".")?value:"./"+value;
    }
}
