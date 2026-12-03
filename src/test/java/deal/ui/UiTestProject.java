package deal.ui;

import java.io.IOException;
import java.nio.file.*;

/** Test host stages framework bytes; core compiles the ordinary module closure. */
final class UiTestProject {
    private UiTestProject() {}
    static int compile(Path entry,Path output,Path diagnostics) throws IOException {
        Path root=Path.of(System.getProperty("deal.ui.frameworkRoot",System.getProperty("user.dir")));
        Path target=entry.toAbsolutePath().getParent().resolve("ui");
        Files.createDirectories(target);
        for(String name:new String[]{"core","store","actions","effects","reconcile","session"})
            Files.copy(root.resolve("ui/"+name+".deal"),target.resolve(name+".deal"),StandardCopyOption.REPLACE_EXISTING);
        return UiCheckpointCompiler.compile(entry,output,diagnostics);
    }
}
