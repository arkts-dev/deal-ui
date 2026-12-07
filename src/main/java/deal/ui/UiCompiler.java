package deal.ui;

import deal.amend.*;
import deal.ast.ImportDeclaration;
import deal.codegen.jvm.JvmNames;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class UiCompiler {
    public enum Target { SWING, PORTABLE }

    public record Result(Path viewSource, Path dealSource, Path outputDirectory, Path generatedDirectory,
                         Path generatedUiJava, Path uiIr, String moduleClass, String uiClass,
                         String bridgeClass, UiModel.CheckedProgram program, Map<String, Path> packFiles) {}

    private final Path fsRoot;
    private final Path frameworkRoot;

    public UiCompiler(Path fsRoot) { this(fsRoot, Path.of(System.getProperty("deal.ui.frameworkRoot", Path.of("").toAbsolutePath().toString()))); }
    public UiCompiler(Path fsRoot, Path frameworkRoot) { this.fsRoot = fsRoot.toAbsolutePath().normalize(); this.frameworkRoot = frameworkRoot.toAbsolutePath().normalize(); }

    public Result compile(Path viewSource, Path output) throws IOException, InterruptedException {
        return compile(viewSource, output, Target.SWING);
    }

    public Result compile(Path viewSource, Path output, Target target) throws IOException, InterruptedException {
        Path view = viewSource.toAbsolutePath().normalize();
        Path destination = output.toAbsolutePath().normalize();
        if (!Files.isRegularFile(view)) throw new IOException("UI source not found: " + view);
        if (Files.exists(destination)) throw new IOException("Output must not exist: " + destination);
        if (!Files.isRegularFile(fsRoot.resolve("build/deal/Main.class"))) throw new IOException("DEAL compiler is not built: " + fsRoot);
        Files.createDirectories(destination);
        Path storageDeclaration = frameworkRoot.resolve("ui/host/storage.d.deal");
        if (!Files.isRegularFile(storageDeclaration)) throw new IOException("Deal UI storage host declaration is missing: " + storageDeclaration);
        Path bindings = destination.resolve("bindings");
        Files.createDirectories(bindings);
        Files.copy(storageDeclaration, bindings.resolve("storage.d.deal"));
        Files.writeString(destination.resolve("deal.json"), "{\n  \"languageVersion\": \"1.6\",\n  \"backend\": \"jvm\",\n  \"moduleRoots\": [\"deal\"],\n  \"externals\": {\n    \"host/storage\": { \"declaration\": \"bindings/storage.d.deal\" }\n  }\n}\n");

        UiModel.ViewModule views = UiParser.parseViews(view, Files.readString(view));
        Map<String, UiModel.PackModule> packs = new LinkedHashMap<>();
        Map<String, Path> packFiles = new LinkedHashMap<>();
        Path deal = null;
        var sourceResolver = UiSourceFiles.resolver(view, frameworkRoot);
        for (UiModel.Import imported : views.imports()) {
            Path exact = view.resolveSibling(imported.specifier()).normalize();
            Path resolved;
            if (Files.isRegularFile(exact) && exact.toString().endsWith(".dealui-pack")) {
                resolved = exact;
            } else {
                var span = imported.span();
                var declaration = new ImportDeclaration(new deal.ast.Span(view.toString(), span.line(), span.column(), span.endLine(), span.endColumn()), imported.alias(), imported.specifier());
                var resolution = UiSourceFiles.resolution(sourceResolver, view, declaration);
                if (resolution instanceof deal.module.SourceModuleResolver.ResolveResult.Resolved selected) {
                    resolved = Path.of(selected.location().normalizedSourcePath());
                } else {
                    Path pack = Path.of(exact + ".dealui-pack");
                    if (Files.isRegularFile(pack)) resolved = pack;
                    else throw UiDiagnostic.compilerBatch(List.of(((deal.module.SourceModuleResolver.ResolveResult.Failure) resolution).diagnostic()), view, views.source());
                }
            }
            if (resolved.toString().endsWith(".dealui-pack")) {
                packs.put(imported.specifier(), UiParser.parsePack(resolved, Files.readString(resolved)));
                packFiles.put(imported.specifier(), resolved);
            } else if (resolved.toString().endsWith(".deal")) {
                if (deal != null && !deal.equals(resolved)) throw new IOException("One application DEAL module is supported per UI bundle");
                deal = resolved;
            }
        }
        if (deal == null) throw new IOException("Root view must import its application DEAL module");
        UiChecker checker = new UiChecker();
        var approved=List.of(new ApprovedRoot(deal.toRealPath().getParent(),"application"),new ApprovedRoot(frameworkRoot.toRealPath(),"framework"));
        checker.importPolicy((importer,imported,resolved)-> {
            String specifier=imported.modulePath();
            try {
                if(Path.of(specifier).isAbsolute())throw escapedDependency(importer,specifier,approved);
                if(resolved!=null && (approvedRoot(resolved,approved)==null||approvedRoot(resolved.toRealPath(),approved)==null))
                    throw escapedDependency(importer,specifier,approved);
            } catch(IOException failure) { throw new java.io.UncheckedIOException(failure); }
        });
        checker.frameworkSources(frameworkRoot);
        String dealSource = Files.readString(deal);
        UiModel.DealModule dealModule;
        try { dealModule=checker.parseDeal(deal,dealSource); }
        catch(java.io.UncheckedIOException failure) { throw failure.getCause(); }
        UiModel.CheckedProgram checked;
        try { checked = checker.check(view, views, deal, dealModule, packs); }
        catch (UiDiagnostic failure) {
            var observed = new LinkedHashMap<String, String>();
            observed.put(view.toString(), views.source()); observed.put(deal.toString(), dealSource);
            packs.forEach((specifier, pack) -> observed.put(packFiles.get(specifier).toString(), pack.source()));
            throw failure.withSources(observed);
        }
        UiDealGenerator.Output generatedDeal;
        try { generatedDeal = new UiDealGenerator(checked, frameworkRoot).generateJvm(); }
        catch (UiDiagnostic failure) { throw failure.withSources(Map.of(view.toString(), views.source(), deal.toString(), dealSource)); }

        Path project = destination.resolve("deal");
        Files.createDirectories(project);
        Path entry = project.resolve("ui_application.deal");
        stageSources(checker.sourceSnapshot(), deal, project, entry, generatedDeal);

        Path generated = destination.resolve("generated");
        Files.createDirectories(generated);
        Path diagnosticReport = destination.resolve("diagnostics.json");
        Process process = new ProcessBuilder(List.of(javaExecutable(), "-Ddeal.home=" + fsRoot, "-cp", fsRoot.resolve("build").toString(), "deal.Main", "compile",
                entry.toString(), "--backend", "jvm", "--output", generated.toString(), "--dump-ir", "--diagnostics-json", diagnosticReport.toString()))
                .directory(fsRoot.toFile()).redirectErrorStream(true).start();
        String compilerOutput = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        int exit = process.waitFor();
        if (exit != 0) {
            if (!Files.isRegularFile(diagnosticReport)) throw new IOException("DEAL compiler failed without its v3 report: " + compilerOutput);
            throw new UiCompilationFailure(exit, Files.readString(diagnosticReport));
        }
        String moduleClass = JvmNames.classNameFor(stripSuffix(entry.getFileName().toString(), ".deal"));
        String bridgeClass = moduleClass + "Bridge";
        Path bridge = generated.resolve(bridgeClass + ".java");
        UiJavaBridgeGenerator.Target bridgeTarget = target == Target.PORTABLE ? UiJavaBridgeGenerator.Target.PORTABLE : UiJavaBridgeGenerator.Target.SWING;
        Files.writeString(bridge, new UiJavaBridgeGenerator(checked, generatedDeal, moduleClass, bridgeClass, bridgeTarget).generate());
        String uiClass = moduleClass + "Main";
        Path generatedUi = generated.resolve(uiClass + ".java");
        Files.writeString(generatedUi, generateMain(uiClass, bridgeClass, target));
        Path ir = destination.resolve("ui.ir.txt");
        Files.writeString(ir, new UiIrDumper().dump(checked) + "generated DEAL " + entry + "\ntyped bridge " + bridge + "\n");
        return new Result(view, deal, destination, generated, generatedUi, ir, moduleClass, uiClass, bridgeClass, checked, Map.copyOf(packFiles));
    }

    public void build(Result result, Path runtimeClasses) throws IOException, InterruptedException {
        Path classes = result.outputDirectory().resolve("classes");
        Files.createDirectories(classes);
        List<String> command = new ArrayList<>(List.of(javacExecutable(), "--release", "25", "-Xlint:all,-serial,-auxiliaryclass,-rawtypes,-unchecked",
            "-cp", runtimeClasses.toAbsolutePath().normalize() + java.io.File.pathSeparator + fsRoot.resolve("build"), "-d", classes.toString()));
        try (var files = Files.list(result.generatedDirectory())) { files.filter(file -> file.toString().endsWith(".java")).sorted().forEach(file -> command.add(file.toString())); }
        run(command, result.outputDirectory(), "generated JVM compilation");
        Path runtimePackage = fsRoot.resolve("build/deal/codegen/jvm");
        Path destination = classes.resolve("deal/codegen/jvm");
        Files.createDirectories(destination);
        try (var files = Files.list(runtimePackage)) {
            for (Path file : files.filter(p -> p.getFileName().toString().matches("Jvm(Runtime|Json)(\\$.*)?\\.class")).toList()) {
                Files.copy(file, destination.resolve(file.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private String generateMain(String uiClass, String bridgeClass, Target target) {
        if (target == Target.PORTABLE) return "public final class " + uiClass + " {\n  private " + uiClass + "() {}\n  public static deal.ui.UiPortableBridge bridge() { return new " + bridgeClass + "(); }\n}\n";
        return "public final class " + uiClass + " {\n  private " + uiClass + "() {}\n  public static void main(String[] args) { deal.ui.UiLauncher.launch(new " + bridgeClass + "()); }\n}\n";
    }

    private void stageSources(SourceSnapshot checked,Path application,Path project,Path entry,UiDealGenerator.Output generated) throws IOException {
        List<ApprovedRoot> roots=List.of(new ApprovedRoot(application.toRealPath().getParent(),"application"),new ApprovedRoot(frameworkRoot.toRealPath(),"framework"));
        var resolver=UiSourceFiles.resolver(application,frameworkRoot);
        var sources=new LinkedHashMap<String,String>();
        checked.modules().forEach((name,unit)->sources.put(name,unit.source()));
        var origins=new LinkedHashMap<String,Path>();
        for(String name:List.of("core","store","actions","effects","reconcile","session")) {
            Path path=frameworkRoot.resolve("ui/"+name+".deal");
            String key=application.resolveSibling("ui/"+name+".deal").toString();
            if(sources.containsKey(key))throw new IOException("Generated framework module conflicts with application dependency");
            sources.put(key,Files.readString(path));
            origins.put(key,path);
        }
        String virtual=application.resolveSibling("ui_application.deal").toString();
        sources.put(virtual,generated.source());
        sources.put(application.toString(),sources.get(application.toString())+generated.appAugmentation());
        var snapshot=SourceAnalysis.check(sources,UiCheckedSource.CLOSED);
        if(snapshot.diagnostics().stream().anyMatch(d->d.severity().equals("error")))
            throw UiDiagnostic.compilerBatch(snapshot.diagnostics(),application,sources.get(application.toString()));
        var targets=new LinkedHashMap<String,Path>();
        for(String module:sources.keySet()) {
            Path path=Path.of(module);
            if(module.equals(virtual))targets.put(module,entry);
            else if(path.isAbsolute())targets.put(module,stageTarget(origins.getOrDefault(module,path).toRealPath(),project,roots));
            else if(module.equals("ui/values.deal"))targets.put(module,stageTarget(frameworkRoot.resolve(module).toRealPath(),project,roots));
            else if(!module.equals("host/storage.d.deal"))throw new IOException("No staging source for "+module);
        }
        for(var unit:targets.entrySet()) {
            var imports=new LinkedHashMap<BindingRef,String>();
            for(var imported:UiSourceFiles.imports(snapshot,unit.getKey()).entrySet()) {
                String specifier=imported.getValue().modulePath();
                if(specifier.equals("host/storage"))continue;
                Path target;
                if(unit.getKey().equals(virtual)&&specifier.startsWith("./ui/"))target=targets.get(application.resolveSibling(specifier+".deal").normalize().toString());
                else {
                    Path resolved=UiSourceFiles.resolve(resolver,origins.getOrDefault(unit.getKey(),Path.of(unit.getKey()).isAbsolute()?Path.of(unit.getKey()):frameworkRoot.resolve(unit.getKey())),imported.getValue());
                    if(approvedRoot(resolved,roots)==null || approvedRoot(resolved.toRealPath(),roots)==null)
                        throw escapedDependency(Path.of(unit.getKey()),specifier,roots);
                    target=stageTarget(resolved.toRealPath(),project,roots);
                }
                imports.put(imported.getKey(),UiSourceFiles.relative(unit.getValue(),target));
            }
            Files.createDirectories(unit.getValue().getParent());
            Files.writeString(unit.getValue(),UiSourceFiles.imports(snapshot,unit.getKey(),imports));
        }
    }

    private Path stageTarget(Path source, Path project, List<ApprovedRoot> roots) throws IOException {
        ApprovedRoot root = approvedRoot(source, roots);
        if (root == null) throw new IOException("DEAL dependency escapes approved roots");
        return project.resolve(root.prefix()).resolve(root.path().relativize(source));
    }

    private ApprovedRoot approvedRoot(Path source, List<ApprovedRoot> roots) {
        ApprovedRoot selected = null;
        for (ApprovedRoot root : roots) if (source.startsWith(root.path()) && (selected == null || root.path().getNameCount() > selected.path().getNameCount())) selected = root;
        return selected;
    }

    private IOException escapedDependency(Path source, String specifier, List<ApprovedRoot> roots) {
        return new IOException("DEAL dependency escape rejected: '" + specifier + "' imported by " + logicalSource(source, roots));
    }

    private String logicalSource(Path source, List<ApprovedRoot> roots) {
        ApprovedRoot root = approvedRoot(source, roots);
        return root == null ? source.getFileName().toString() : root.prefix() + "/" + root.path().relativize(source).toString().replace(java.io.File.separatorChar, '/');
    }

    private record ApprovedRoot(Path path, String prefix) {}
    private void run(List<String> command, Path directory, String label) throws IOException, InterruptedException { Process process = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).start(); String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); int exit = process.waitFor(); if (exit != 0) throw new IOException(label + " failed (" + exit + "):\n" + output); }
    private String stripSuffix(String value, String suffix) { return value.endsWith(suffix) ? value.substring(0, value.length() - suffix.length()) : value; }
    private String javaExecutable() { return Path.of(System.getProperty("java.home"), "bin", "java").toString(); }
    private String javacExecutable() { return Path.of(System.getProperty("java.home"), "bin", "javac").toString(); }
}
