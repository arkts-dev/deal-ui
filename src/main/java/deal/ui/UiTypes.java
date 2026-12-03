package deal.ui;

import deal.ast.*;
import deal.checker.NameResolver;
import deal.lexer.Lexer;
import deal.parser.Parser;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/** Source spelling projection only. Never manufactures semantic nominal identities. */
final class UiTypes {
    private UiTypes() {}
    static TypeNode parse(String text) {
        String source = "class Value { field: " + text + "; }";
        var lexed = new Lexer(source, "ui-type").tokenize();
        var parsed = new Parser(lexed.tokens(), "ui-type").parse();
        var errors = new ArrayList<>(lexed.diagnostics()); errors.addAll(parsed.diagnostics());
        if (errors.stream().anyMatch(d -> d.severity().equals("error")))
            throw new IllegalArgumentException(errors.stream().filter(d -> d.severity().equals("error")).findFirst().orElseThrow().message());
        TypeNode node = ((ClassDeclaration)parsed.program().statements().getFirst()).fields().getFirst().type();
        validateNullish(node);
        return node;
    }
    static void validateNullish(TypeNode node) {
        // Validate syntax/qualifier positions with the core resolver before the
        // declaring context is available. Nominals are erased only for this
        // shape check; checked contexts retain the actual defining identities.
        TypeNode shape = renameNode(node, name -> List.of("number","string","boolean","null","undefined","unknown","Error","void","never","Record<string, unknown>","Record<string, string>").contains(name) ? name : "unknown");
        var resolver = new NameResolver("ui-type", UiCheckedSource.CLOSED);
        resolver.resolve(new ProgramNode(node.span(), List.of(new ClassDeclaration(node.span(), "UiTypeShape", List.of()))));
        resolver.resolveTypeNode(shape);
        resolver.diagnostics().stream().filter(d -> d.severity().equals("error")).findFirst().ifPresent(d -> { throw new IllegalArgumentException(d.message()); });
    }
    static UiModel.TypeRef project(TypeNode node) {
        return switch (node) {
            case NamedType n -> new UiModel.TypeRef(n.name(), false, false);
            case QualifiedType q -> new UiModel.TypeRef(q.moduleName() + "." + q.typeName(), false, false);
            case ArrayType a -> project(a.elementType()).arrayOf(a.readonly());
            case NullableType n -> n.undefinedMember() ? project(n.innerType()).withUndefined(true) : project(n.innerType()).withOptional(true);
            case FunctionType f -> new UiModel.TypeRef(functionText(f, UnaryOperator.identity()), false, false);
        };
    }
    static String rename(String name, UnaryOperator<String> names) {
        return name.contains("=>") ? functionText((FunctionType)parse(name), names) : names.apply(name);
    }
    private static TypeNode renameNode(TypeNode node, UnaryOperator<String> names) {
        return switch(node) {
            case NamedType n -> new NamedType(n.span(),names.apply(n.name()));
            case QualifiedType q -> new NamedType(q.span(),names.apply(q.moduleName()+"."+q.typeName()));
            case ArrayType a -> new ArrayType(a.span(),renameNode(a.elementType(),names),a.readonly());
            case NullableType n -> new NullableType(n.span(),renameNode(n.innerType(),names),n.undefinedMember());
            case FunctionType f -> new FunctionType(f.span(),f.params().stream().map(p -> new FunctionTypeParam(p.span(),p.name(),renameNode(p.type(),names))).toList(),renameNode(f.returnType(),names),f.isAsync());
        };
    }
    private static String text(TypeNode node, UnaryOperator<String> names) {
        if (node instanceof FunctionType f) return functionText(f, names);
        if (node instanceof NamedType n) return names.apply(n.name());
        if (node instanceof QualifiedType q) return names.apply(q.moduleName() + "." + q.typeName());
        if (node instanceof NullableType n) return "(" + text(n.innerType(), names) + ") | " + (n.undefinedMember() ? "undefined" : "null");
        var a = (ArrayType)node;
        return (a.readonly() ? "readonly " : "") + "(" + text(a.elementType(), names) + ")[]";
    }
    private static String functionText(FunctionType f, UnaryOperator<String> names) {
        var parameters = new ArrayList<String>();
        for (var parameter : f.params()) parameters.add(parameter.name() + ": " + text(parameter.type(), names));
        String result = text(f.returnType(), names);
        return "(" + String.join(", ", parameters) + ") => " + (f.isAsync() ? "Promise<" + result + ">" : result);
    }
}
