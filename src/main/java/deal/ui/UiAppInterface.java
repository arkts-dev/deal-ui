package deal.ui;

import deal.amend.AmendWorkspace;
import deal.amend.CompilerProtocol.Inspection;
import deal.ast.ArrayType;
import deal.ast.ClassDeclaration;
import deal.ast.ExportDeclaration;
import deal.ast.FunctionDeclaration;
import deal.ast.NamedType;
import deal.ast.NullableType;
import deal.ast.QualifiedType;
import deal.ast.TypeNode;
import deal.lexer.Lexer;
import deal.parser.Parser;
import deal.ui.AppInterfaceSnapshot.FieldSnapshot;
import deal.ui.AppInterfaceSnapshot.TypeSnapshot;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/** Projects application conventions from DEAL syntax and compiler-issued declaration identities. */
final class UiAppInterface {
    private UiAppInterface() {}

    static AppInterfaceSnapshot inspect(String source, String path) {
        return inspect(source, path, AmendWorkspace.inspect(source, path, DealUiDealSource.ADAPTER));
    }

    static AppInterfaceSnapshot inspect(String source, String path, Inspection inspection) {
        var program = new Parser(new Lexer(DealUiDealSource.parserSource(source), path).tokenize().tokens(), path)
                .parse().program();
        var functions = new LinkedHashMap<String, FunctionDeclaration>();
        var classes = new LinkedHashMap<String, ClassDeclaration>();
        for (var statement : program.statements()) {
            var declaration = statement instanceof ExportDeclaration exported ? exported.declaration() : statement;
            if (declaration instanceof FunctionDeclaration function) functions.put(function.name(), function);
            if (declaration instanceof ClassDeclaration clazz) classes.put(clazz.name(), clazz);
        }
        var initial = functions.get("initialState");
        if (initial == null || initial.isExternal()) return null;
        String root = typeName(initial.returnType());
        if (!classes.containsKey(root)) return null;
        var actionNames = new LinkedHashSet<String>();
        for (var function : functions.values()) {
            if (function.params().size() == 2 && typeName(function.params().getFirst().type()).equals(root)
                    && typeName(function.returnType()).equals(root)) {
                actionNames.add(typeName(function.params().get(1).type()));
            }
        }
        var classIds = new LinkedHashMap<String, deal.amend.CompilerProtocol.SemanticId>();
        for (var symbol : inspection.symbols()) if (symbol.kind().equals("class")) classIds.put(symbol.name(), symbol.id());
        List<TypeSnapshot> types = classes.values().stream().filter(clazz -> !actionNames.contains(clazz.name()))
                .map(clazz -> typeSnapshot(clazz, classIds.get(clazz.name()))).toList();
        List<TypeSnapshot> actions = actionNames.stream().map(classes::get).filter(Objects::nonNull)
                .map(clazz -> typeSnapshot(clazz, classIds.get(clazz.name()))).toList();
        List<String> capabilities = UiCapabilities.read(source, path);
        return new AppInterfaceSnapshot("app-interface-v1",
                AmendWorkspace.digest(root + "|" + types + "|" + actions + "|" + capabilities),
                root, types, actions, capabilities);
    }

    private static TypeSnapshot typeSnapshot(ClassDeclaration clazz, deal.amend.CompilerProtocol.SemanticId id) {
        return new TypeSnapshot(id, clazz.name(), clazz.fields().stream().map(field -> new FieldSnapshot(
                field.name(), typeName(field.type()), field.optional(), field.type() instanceof ArrayType)).toList());
    }

    private static String typeName(TypeNode type) {
        return switch (type) {
            case NamedType value -> value.name();
            case QualifiedType value -> value.moduleName() + "." + value.typeName();
            case ArrayType value -> typeName(value.elementType()) + "[]";
            case NullableType value -> typeName(value.innerType()) + "?";
            default -> type.toString();
        };
    }
}
