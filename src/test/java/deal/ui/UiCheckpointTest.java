package deal.ui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;

/** Production downstream compilation and real JS session/checkpoint execution. */
public final class UiCheckpointTest {
    private UiCheckpointTest() {}
    public static void main(String[] args) throws Exception {
        Path root=Path.of(System.getProperty("user.dir")).toAbsolutePath();
        Path stage=root.resolve("build/checkpoint-test"),src=stage.resolve("src");Files.createDirectories(src);
        Path fixtures=root.resolve("src/test/fixtures/js-session");
        for(String name:new String[]{"app.deal","callbacks.deal","checkpoint.deal"})Files.copy(fixtures.resolve(name),src.resolve(name),StandardCopyOption.REPLACE_EXISTING);
        String pack="export class ButtonProps { text:string; accessibilityLabel:string = \"\"; onClick?:Action; }\nexport component Button(props:ButtonProps):View { event onClick; capability \"renderer.test.button\"; }\nexport class ColumnProps {}\nexport component Column(props:ColumnProps):View { children; capability \"renderer.test.column\"; }\n";
        pack += "export class IntProps { value:number; }\nexport component IntText(props:IntProps):View { capability \"renderer.test.number\"; }\n";
        Path packFile=stage.resolve("platform.dealui-pack");Files.writeString(packFile,pack);
        String app=Files.readString(src.resolve("app.deal")),view=Files.readString(fixtures.resolve("app.dealui"));
        var generated=UiSourceGenerator.generate(src.resolve("app.dealui"),view,src.resolve("app.deal"),app,Map.of("./platform.dealui-pack",UiParser.parsePack(packFile,pack)),root,Map.of("host/work","export function run(value:number):Promise<number>;"));
        Files.writeString(src.resolve("app.deal"),UiSourceGenerator.compilerSource(app)+generated.augmentation());
        Files.writeString(src.resolve("experience_entry.deal"),"import * as proof from \"./checkpoint\";\n"+generated.source()+"\nexport function proofInitial():proof.State{return proof.initial();}\nexport function proofVerify(s:proof.State):void{proof.verify(s);}\nexport function proofRecursive():proof.Node{return proof.recursive();}\n");
        Files.writeString(stage.resolve("work.d.deal"),"export function run(value:number):Promise<number>;");
        Files.writeString(stage.resolve("deal.json"),"{\"languageVersion\":\"1.6\",\"moduleRoots\":[\"src\"],\"externals\":{\"host/work\":{\"declaration\":\"work.d.deal\"}}}");
        Path output=stage.resolve("out");
        if(UiTestProject.compile(src.resolve("experience_entry.deal"),output,stage.resolve("diagnostics.json"))!=0)throw new AssertionError("Checkpoint compilation failed");
        // The host half of this suite needs a fixture host the caller supplies;
        // an absent one is reported by name instead of failing as an index error.
        if(args.length==0){System.out.println("UiCheckpointTest: skipping the host half - no fixture host was supplied");return;}
        Path host=Path.of(args[0]).toAbsolutePath();
        if(!Files.isDirectory(host)){System.out.println("UiCheckpointTest: skipping the host half - the supplied fixture host is absent: "+host);return;}
        Process child=new ProcessBuilder("node",root.resolve("src/test/js/checkpoint.test.js").toString(),output.toString(),host.toString()).inheritIO().start();
        if(child.waitFor()!=0)throw new AssertionError("Checkpoint test failed");
        // A host may require its own admission/bootstrap dependencies. Give that bootstrap the
        // exact pack compiled above, rather than asking it to admit this fixture as another pack.
        var command=new java.util.ArrayList<String>();command.add("node");
        if(args.length>1){command.add("--require");command.add(Path.of(args[1]).toAbsolutePath().toString());}
        command.add(root.resolve("src/test/js/session.test.js").toString());command.add(output.toString());command.add(host.toString());
        var session=new ProcessBuilder(command).inheritIO();
        session.environment().put("DEAL_UI_TEST_PACK",packFile.toAbsolutePath().toString());
        child=session.start();
        if(child.waitFor()!=0)throw new AssertionError("Session lifecycle test failed");
    }
}
