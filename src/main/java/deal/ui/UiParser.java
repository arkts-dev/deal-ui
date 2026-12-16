package deal.ui;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class UiParser {
    private enum K { ID, STRING, NUMBER, TEMPLATE, SYMBOL, EOF }
    private record T(K kind, String text, int line, int column, int endLine, int endColumn) {}

    private final Path file;
    private final String source;
    private final List<T> tokens;
    private int position;
    private final Map<UiModel.Span,UiModel.SyntaxEnvelope> geometry=new LinkedHashMap<>();
    private UiModel.Span lastBody;

    private UiParser(Path file, String source) {
        this.file = file;
        this.source = source;
        try {
            tokens = lex(source);
        } catch (UiDiagnostic failure) {
            throw new UiDiagnostic(failure.code(), failure.getMessage(), file, failure.line(), failure.column(),
                    failure.endLine(), failure.endColumn(), failure.expected(), failure.actual()).withSources(Map.of(file.toString(), source));
        }
    }

    public static UiModel.ViewModule parseViews(Path file, String source) {
        try { return new UiParser(file, source).views(source); }
        catch (UiDiagnostic failure) { throw failure.withSources(Map.of(file.toString(), source)); }
    }

    public static UiModel.PackModule parsePack(Path file, String source) {
        try { return new UiParser(file, source).pack(source); }
        catch (UiDiagnostic failure) { throw failure.withSources(Map.of(file.toString(), source)); }
    }

    private UiModel.ViewModule views(String source) {
        List<UiModel.Import> imports = imports();
        List<UiModel.View> views = new ArrayList<>();
        while (!at(K.EOF)) {
            boolean root = match("@ui-root");
            boolean exported = match("export");
            T start = require("view");
            String name = id();
            require("(");
            List<UiModel.Parameter> parameters = new ArrayList<>();
            if (!at(")")) {
                do {
                    String parameter = id();
                    require(":");
                    if (parameters.stream().anyMatch(existing -> existing.name().equals(parameter))) fail("UI1010", "Duplicate parameter '" + parameter + "'", peek());
                    parameters.add(new UiModel.Parameter(parameter, type()));
                } while (match(",") && !at(")"));
            }
            require(")");
            require(":");
            require("View");
            var body=nodes();
            geometry.put(span(start),new UiModel.SyntaxEnvelope(lastBody,null));
            views.add(new UiModel.View(exported, root, name, parameters, body, span(start)));
        }
        if (views.isEmpty()) fail("UI1001", "At least one view is required", peek());
        return new UiModel.ViewModule(imports, views, source, geometry);
    }

    private UiModel.PackModule pack(String source) {
        List<UiModel.Import> imports = imports();
        String version = "unversioned";
        if (match("pack")) {
            require("version");
            version = string();
            require(";");
        }
        Map<String, UiModel.PackClass> classes = new LinkedHashMap<>();
        Map<String, UiModel.Component> components = new LinkedHashMap<>();
        Map<String, UiModel.Token> tokens = new LinkedHashMap<>();
        while (!at(K.EOF)) {
            require("export");
            T start = peek();
            if (match("class")) {
                String name = id();
                if (name.equals("Error")) fail("UI1010", "Cannot redeclare builtin Error", start);
                require("{");
                List<UiModel.Field> fields = new ArrayList<>();
                while (!match("}")) {
                    T field = peek();
                    String fieldName = id();
                    boolean optional = match("?");
                    require(":");
                    UiModel.TypeRef type = type();
                    UiModel.Expr value = match("=") ? packDefault() : null;
                    match(";");
                    if (fields.stream().anyMatch(existing -> existing.name().equals(fieldName))) fail("UI1010", "Duplicate field '" + fieldName + "'", field);
                    fields.add(new UiModel.Field(fieldName, type, value, span(field), optional));
                }
                duplicate(classes, name, new UiModel.PackClass(name, fields, span(start)));
            } else if (match("component")) {
                String name = id();
                require("(");
                require("props");
                require(":");
                String props = qualified();
                require(")");
                require(":");
                require("View");
                List<UiModel.Contract> contracts = new ArrayList<>();
                if (match("{")) {
                    while (!match("}")) {
                        if (match("children")) {
                            boolean required = match("required");
                            if (!required) match("optional");
                            String componentType = null;
                            if (at(K.ID)) {
                                StringBuilder types = new StringBuilder(qualified());
                                while (match("|")) types.append('|').append(qualified());
                                componentType = types.toString();
                            }
                            contracts.add(new UiModel.Children(required, componentType));
                        } else if (match("parent")) {
                            require("required");
                            StringBuilder types = new StringBuilder(qualified());
                            while (match("|")) types.append('|').append(qualified());
                            contracts.add(new UiModel.Parent(types.toString()));
                        } else if (match("event")) {
                            String prop = id();
                            UiModel.TypeRef payload = null;
                            if (match("(")) {
                                require("payload");
                                require(":");
                                payload = type();
                                require(")");
                            }
                            contracts.add(new UiModel.Event(prop, payload));
                        } else if (match("accessibility")) {
                            contracts.add(new UiModel.Accessibility(id()));
                        } else if (match("token")) {
                            contracts.add(new UiModel.TokenProp(id()));
                        } else if (match("capability")) {
                            contracts.add(new UiModel.Capability(string()));
                        } else fail("UI1002", "Expected component contract", peek());
                        require(";");
                    }
                } else require(";");
                duplicate(components, name, new UiModel.Component(name, props, contracts, span(start)));
            } else if (match("token")) {
                String name = id();
                require(":");
                UiModel.TypeRef type = type();
                UiModel.Expr value = match("=") ? packDefault() : null;
                require(";");
                duplicate(tokens, name, new UiModel.Token(name, type, value, span(start)));
            } else fail("UI1003", "Expected pack class, component, or token", peek());
        }
        return new UiModel.PackModule(version, sha256(source), imports, classes, components, tokens, source);
    }

    private List<UiModel.Import> imports() {
        List<UiModel.Import> result = new ArrayList<>();
        while (at("import")) {
            T start = take();
            if (!at("*")) unsupported("UI1020", "Named/default/side-effect imports are not supported; use import * as alias from \"module\"", peek());
            require("*");
            require("as");
            String alias = id();
            require("from");
            String specifier = string();
            match(";");
            result.add(new UiModel.Import(alias, specifier, span(start)));
        }
        return List.copyOf(result);
    }

    private List<UiModel.Node> nodes() {
        T open=peek(); require("{");
        List<UiModel.Node> result = new ArrayList<>();
        while (!at("}") && !at(K.EOF)) result.add(node());
        require("}");
        lastBody=span(open);
        return List.copyOf(result);
    }

    private UiModel.Node node() {
        T start = peek();
        if (at("if")) unsupported("UI1021", "Imperative if is not a view node; use When(condition) { ... } Else { ... }", start);
        if (at("<")) unsupported("UI1021", "JSX is not supported; use a named component invocation", start);
        if (atNamespacedStructural("When") || atNamespacedStructural("ForEach")) {
            String structural = tokens.get(position + 2).text();
            fail(
                "UI1014",
                "Structural control flow is not namespaced; write " + structural + "(...) instead of ui." + structural + "(...)",
                start
            );
        }
        if (at("When")) return whenNode(false);
        if (match("ForEach")) {
            require("(");
            if (!at(K.ID)) unsupported("UI1022", "ForEach requires a direct collection path; prepare computed collections in DEAL", peek());
            UiModel.PathExpr source = path();
            if (!at(",")) unsupported("UI1022", "ForEach requires a direct collection path; prepare computed collections in DEAL", peek());
            require(",");
            String item = id();
            require(":");
            UiModel.TypeRef itemType = type();
            require(",");
            require("key");
            require(":");
            UiModel.PathExpr key = path();
            require(")");
            var body=nodes();
            geometry.put(span(start),new UiModel.SyntaxEnvelope(lastBody,null));
            return new UiModel.ForEach(source, new UiModel.Parameter(item, itemType), key, body, span(start));
        }
        String name = qualified();
        T argumentStart=peek(); require("(");
        Map<String, UiModel.Expr> arguments = new LinkedHashMap<>();
        if (!at(")")) {
            do {
                if (at("{")) unsupported("UI1023", "Object-wrapped props are not supported; write Component(prop: value)", peek());
                if (!at(K.ID) || position + 1 >= tokens.size() || !tokens.get(position + 1).text().equals(":"))
                    unsupported("UI1023", "Positional arguments are not supported; write Component(prop: value)", peek());
                String argument = id();
                require(":");
                if (arguments.putIfAbsent(argument, expression()) != null) fail("UI1004", "Duplicate argument '" + argument + "'", start);
            } while (match(",") && !at(")"));
        }
        require(")");
        UiModel.Span argumentSpan=span(argumentStart);
        UiModel.Span childBlock = null;
        List<UiModel.Node> children = List.of();
        if (at("{")) {
            T childStart = peek();
            children = nodes();
            childBlock = span(childStart);
        }
        match(";");
        geometry.put(span(start),new UiModel.SyntaxEnvelope(childBlock,argumentSpan));
        return new UiModel.Call(name, arguments, children, childBlock, span(start));
    }

    private UiModel.When whenNode(boolean implicitElseBody) {
        T start = require("When");
        require("(");
        UiModel.Expr condition = expression();
        require(")");
        List<UiModel.Node> yes = nodes();
        List<UiModel.Node> no = List.of();
        if (match("Else")) {
            if (at("When")) no = List.of(whenNode(true));
            else if (at("{")) no = nodes();
            else fail("UI1009", "Expected '{' or 'When' after Else", peek());
        }
        UiModel.Span span = span(start);
        if (implicitElseBody) geometry.put(span, new UiModel.SyntaxEnvelope(null, null, true));
        return new UiModel.When(condition, yes, no, span);
    }

    private UiModel.Expr expression() {
        UiModel.Expr value = binary(1);
        rejectExpressionToken();
        if (at("?")) {
            fail(
                "UI1015",
                "Conditional expressions are not part of Deal UI; render alternatives with When(condition) { ... } Else { ... }",
                peek()
            );
        }
        return value;
    }

    private UiModel.Expr binary(int level) {
        if (level == 7) return unary();
        UiModel.Expr left = binary(level + 1);
        while (at(K.SYMBOL) && precedence(peek().text()) == level) {
            T operator = take();
            left = new UiModel.Binary(operator.text(), left, binary(level + 1), span(operator));
        }
        return left;
    }

    private int precedence(String operator) {
        return switch (operator) {
            case "||" -> 1;
            case "&&" -> 2;
            case "===", "!==" -> 3;
            case "<", "<=", ">", ">=" -> 4;
            case "+", "-" -> 5;
            case "*", "/" -> 6;
            default -> 0;
        };
    }

    private UiModel.Expr unary() {
        T start = peek();
        if (at("[") || at("{") || at(K.TEMPLATE)) unsupported("UI1024", "Array/object/template literals are not view expressions; prepare a field in DEAL", start);
        if (at("<")) unsupported("UI1021", "JSX/type assertions are not view expressions; use named components and checked DEAL fields", start);
        if (at("typeof") || at("instanceof") || at("~")) unsupported("UI1025", "Operator '" + start.text() + "' is not supported in view expressions; compute a field in DEAL", start);
        if (match("!") || match("-")) return new UiModel.Unary(previous().text(), unary(), span(start));
        if (match("(")) {
            UiModel.Expr value = expression();
            require(")");
            return value;
        }
        if (match("has")) {
            require("(");
            UiModel.PathExpr value = path();
            require(")");
            return new UiModel.Has(value, span(start));
        }
        if (match("action")) {
            String name = qualified();
            if (!at("{")) {
                T token = peek();
                throw new UiDiagnostic("UI1009",
                        "Expected '{' after action " + name + "; action bindings use field initializers, not function-call arguments",
                        file, token.line(), token.column(), token.endLine(), token.endColumn(),
                        "action " + name + " { field: value }; omit fields for a parameterless action",
                        token.kind() == K.EOF ? "end of input" : token.text());
            }
            require("{");
            Map<String, UiModel.Expr> fields = new LinkedHashMap<>();
            while (!match("}")) {
                String field = id();
                require(":");
                if (fields.putIfAbsent(field, expression()) != null) fail("UI1005", "Duplicate action field '" + field + "'", start);
                match(",");
            }
            return new UiModel.Action(name, fields, span(start));
        }
        if (match("null")) return new UiModel.Literal(null, "null", span(start));
        if (match("true") || match("false")) return new UiModel.Literal(previous().text().equals("true"), "boolean", span(start));
        if (at(K.STRING)) return new UiModel.Literal(string(), "string", span(start));
        if (at(K.NUMBER)) return new UiModel.Literal(Double.parseDouble(take().text()), "number", span(start));
        UiModel.PathExpr value = path();
        if (at("(")) {
            String presence = presenceHint(value);
            fail("UI1016", "Function calls are not supported in view expressions. " + (presence == null
                    ? "Compute this value in DEAL and bind a state/row field."
                    : "Use " + presence + " for an optional field or Record entry on a nonnull receiver; otherwise check it in DEAL."), peek());
        }
        return value;
    }

    private String presenceHint(UiModel.PathExpr callee) {
        if (!callee.parts().equals(List.of("Object", "hasOwn"))) return null;
        int i = position + 1; // Start after '('. The EOF sentinel ends lookahead.
        if (tokens.get(i).kind() != K.ID) return null;
        StringBuilder receiver = new StringBuilder(tokens.get(i++).text());
        while (symbolAt(i, ".")) {
            if (tokens.get(++i).kind() != K.ID) return null;
            receiver.append('.').append(tokens.get(i++).text());
        }
        if (!symbolAt(i, ",")) return null;
        T field = tokens.get(++i);
        if (field.kind() != K.STRING || !field.text().matches("[A-Za-z_$][A-Za-z0-9_$]*") || !symbolAt(i + 1, ")")) return null;
        return "has(" + receiver + "." + field.text() + ")";
    }

    private boolean symbolAt(int index, String text) {
        T token = tokens.get(index);
        return token.kind() == K.SYMBOL && token.text().equals(text);
    }

    private void rejectExpressionToken() {
        T token = peek();
        if (at("==") || at("!=")) unsupported("UI1026", "Coercing equality '" + token.text() + "' is not supported. Strict ===/!== do not coerce and distinguish null from undefined; choose the intended comparison in DEAL", token);
        if (at("??")) unsupported("UI1027", "Nullish coalescing is not supported in views; prepare the fallback in DEAL", token);
        if (at("?.")) unsupported("UI1028", "Optional chaining is not supported in views; prepare a safe field in DEAL or use When/has", token);
        if (at("[")) unsupported("UI1029", "Indexing is not supported in views; use ForEach or prepare a selected field in DEAL", token);
        if (at("!")) unsupported("UI1030", "Postfix non-null assertion is not supported; check presence in DEAL", token);
        if (at(K.TEMPLATE)) unsupported("UI1024", "Tagged templates are not view expressions; prepare text in DEAL", token);
        if (List.of("%", "**", "&", "|", "^", "~", "<<", ">>", ">>>", "as", "typeof", "instanceof").contains(token.text()) && token.kind() != K.STRING)
            unsupported("UI1025", "Operator '" + token.text() + "' is not supported in view expressions; compute a field in DEAL", token);
        if (List.of("=", "+=", "-=", "*=", "/=", "%=", "**=", "&&=", "||=", "??=", "&=", "|=", "^=", "<<=", ">>=", ">>>=", "++", "--").contains(token.text()) && token.kind() == K.SYMBOL)
            unsupported("UI1031", "Assignment/update is not supported in declarative views; dispatch an action to a DEAL update", token);
    }

    private void unsupported(String code, String message, T token) {
        throw new UiDiagnostic(code, message, file, token.line(), token.column(), token.endLine(), token.endColumn(),
                "supported declarative view syntax", token.text())
                .withFacts(new deal.diagnostics.DiagnosticFacts(code, "ui.parse", "supported declarative view syntax", token.text(),
                        List.of("Compute application values in DEAL; bind declared fields or use When/ForEach in the view."), List.of(), null, null, null,
                        new deal.diagnostics.DiagnosticFacts.SyntaxContext(switch (code) {
                            case "UI1020" -> "ui.import";
                            case "UI1021" -> "ui.node";
                            case "UI1022" -> "ui.foreach";
                            case "UI1023" -> "ui.invocation";
                            default -> "ui.expression";
                        }, List.of("declarative expression/node"), token.kind().name(), token.text(), token.text().length(), false)))
                .withSources(Map.of(file.toString(), source));
    }

    private UiModel.Expr packDefault() {
        T start = peek();
        if (match("-")) {
            T number = take();
            if (number.kind() == K.NUMBER) return new UiModel.Literal(-Double.parseDouble(number.text()), "number", span(start));
            fail("UI1006", "Expected numeric pack default", number);
        }
        if (match("[")) {
            List<UiModel.Expr> values = new ArrayList<>();
            if (!at("]")) do values.add(packDefault()); while (match(",") && !at("]"));
            require("]");
            return new UiModel.Literal(List.copyOf(values), "array", span(start));
        }
        if (match("{")) {
            Map<String, UiModel.Expr> values = new LinkedHashMap<>();
            if (!at("}")) do { String name = id(); require(":"); values.put(name, packDefault()); } while (match(",") && !at("}"));
            require("}");
            return new UiModel.Literal(Map.copyOf(values), "object", span(start));
        }
        return unary();
    }

    private UiModel.PathExpr path() {
        T start = peek();
        List<String> parts = new ArrayList<>();
        parts.add(id());
        while (match(".")) parts.add(id());
        return new UiModel.PathExpr(parts, span(start));
    }

    private UiModel.TypeRef type() {
        T start = peek(); int begin = position, parentheses = 0, brackets = 0, angles = 0;
        while (!at(K.EOF)) {
            String text = peek().text();
            if (parentheses == 0 && brackets == 0 && angles == 0 && List.of(",", ")", ";", "=", "}").contains(text)) break;
            if (text.equals("(")) parentheses++; else if (text.equals(")")) parentheses--;
            else if (text.equals("[")) brackets++; else if (text.equals("]")) brackets--;
            else if (text.equals("<")) angles++; else if (text.equals(">")) angles--;
            take();
        }
        String text = tokens.subList(begin, position).stream().map(T::text).collect(java.util.stream.Collectors.joining(" "));
        try { return UiTypes.project(UiTypes.parse(text)); }
        catch (IllegalArgumentException failure) { fail("UI1007", failure.getMessage(), start); return null; }
    }
    private String qualified() {
        StringBuilder value = new StringBuilder(id());
        while (match(".")) value.append('.').append(id());
        return value.toString();
    }
    private String id() {
        if (!at(K.ID)) fail("UI1007", "Expected identifier", peek());
        return take().text();
    }
    private String string() {
        if (!at(K.STRING)) fail("UI1008", "Expected string literal", peek());
        return take().text();
    }
    private UiModel.Span span(T token) {
        T end = position == 0 ? token : previous();
        if (end.line() < token.line() || end.line() == token.line() && end.column() < token.column()) end = token;
        return new UiModel.Span(file, token.line(), token.column(), end.endLine(), end.endColumn());
    }
    private T peek() { return tokens.get(position); }
    private T previous() { return tokens.get(position - 1); }
    private T take() { return tokens.get(position++); }
    private boolean atNamespacedStructural(String name) {
        return position + 2 < tokens.size()
            && tokens.get(position).kind() == K.ID
            && tokens.get(position + 1).kind() == K.SYMBOL
            && tokens.get(position + 2).kind() == K.ID
            && tokens.get(position).text().equals("ui")
            && tokens.get(position + 1).text().equals(".")
            && tokens.get(position + 2).text().equals(name);
    }
    private boolean at(K kind) { return peek().kind() == kind; }
    private boolean at(String text) { return (at(K.ID) || at(K.SYMBOL)) && peek().text().equals(text); }
    private boolean match(String text) { if (!at(text)) return false; position++; return true; }
    private T require(String text) {
        if (!at(text)) {
            T token = peek();
            throw new UiDiagnostic("UI1009", "Expected '" + text + "'", file,
                    token.line(), token.column(), token.endLine(), token.endColumn(), text, token.kind() == K.EOF ? "end of input" : token.text());
        }
        return take();
    }
    private void fail(String code, String message, T token) {
        throw new UiDiagnostic(code, message, file, token.line(), token.column(), token.endLine(), token.endColumn(),
                "", token.kind() == K.EOF ? "end of input" : token.text());
    }
    private <V> void duplicate(Map<String, V> map, String name, V value) { if (map.putIfAbsent(name, value) != null) fail("UI1010", "Duplicate declaration '" + name + "'", previous()); }

    private static List<T> lex(String source) {
        var core = new deal.lexer.Lexer(source, "<source>").tokenize();
        // Core comments are intentionally metadata-free. Discover the UI-only
        // root marker in token gaps; never interpret strings/templates as comments.
        var selected = new java.util.TreeMap<Integer,T>();
        var cursor = new deal.source.ScalarSourceCursor(source);
        for (var token : core.tokens()) {
            int start=token.startScalarOffset();
            String gap=source.substring(cursor.index(),start);
            var marker=java.util.regex.Pattern.compile("/\\*[\\s\\S]*?\\*/|//[^\\r\\n]*").matcher(gap);
            while(marker.find()) {
                if(!marker.group().trim().equals("// @ui-root"))continue;
                int offset=cursor.index()+marker.start();
                var position=new deal.source.ScalarSourceCursor(source);
                while(position.index()<offset)position.advance();
                selected.put(offset,new T(K.ID,"@ui-root",position.line(),position.column(),position.line(),position.column()+marker.end()-marker.start()-1));
            }
            while(cursor.index()<start)cursor.advance();
            int line=cursor.line(),column=cursor.column();
            while(cursor.index()<token.endScalarOffset())cursor.advance();
            K kind=switch(token.type()) {
                case STRING_LITERAL -> K.STRING;
                case NUMBER_LITERAL -> K.NUMBER;
                case TEMPLATE_LITERAL -> K.TEMPLATE;
                case EOF -> K.EOF;
                default -> Character.isJavaIdentifierStart(token.lexeme().charAt(0)) ? K.ID : K.SYMBOL;
            };
            String value=token.lexeme();
            if(kind==K.STRING||kind==K.NUMBER) {
                for(var diagnostic:core.diagnostics()) if(diagnostic.severity().equals("error") && diagnostic.range().startScalarOffset()>=start && diagnostic.range().startScalarOffset()<token.endScalarOffset())
                    throw new UiDiagnostic(kind==K.NUMBER?"UI1006":"UI1012",diagnostic.message(),Path.of("<source>"),line,column);
                String literalSource="function uiLiteral(): unknown { return "+token.lexeme()+"; }";
                var parsed=new deal.parser.Parser(new deal.lexer.Lexer(literalSource,"ui-literal").tokenize().tokens(),"ui-literal").parse();
                var function=(deal.ast.FunctionDeclaration)parsed.program().statements().getFirst();
                var literal=(deal.ast.LiteralExpr)((deal.ast.ReturnStatement)function.body().statements().getFirst()).expr().orElseThrow();
                if(literal.value() instanceof deal.ast.LiteralValue.StringLiteral string)value=string.value();
                else {
                    double number=((deal.ast.LiteralValue.NumberLiteral)literal.value()).value();
                    if(!Double.isFinite(number))throw new UiDiagnostic("UI1006","Numeric literal must be finite",Path.of("<source>"),line,column);
                    value=Double.toString(number);
                }
            }
            // An EOF diagnostic points to an insertion, not a character after the source.
            selected.put(start,new T(kind,value,line,column,cursor.line(),kind==K.EOF ? column-1 : Math.max(1,cursor.column()-1)));
        }
        for(var diagnostic:core.diagnostics()) if(diagnostic.code().equals("E1004")||diagnostic.code().equals("E1003")||diagnostic.code().equals("E1052"))
            throw new UiDiagnostic(diagnostic.code().equals("E1004")?"UI1011":"UI1012",diagnostic.message(),Path.of("<source>"),diagnostic.range().startLine(),diagnostic.range().startColumn());
        // DEAL separates shift spellings because they are outside its grammar.
        // Coalesce only these adjacent punctuation tokens for UI rejection ranges.
        var result=new ArrayList<T>();
        for(var token:selected.values()) {
            if(!result.isEmpty()) {
                var previous=result.getLast();
                String spelling=previous.text()+token.text();
                if(previous.kind()==K.SYMBOL && token.kind()==K.SYMBOL && previous.endLine()==token.line()
                        && previous.endColumn()+1==token.column() && List.of("<<",">>",">>>").contains(spelling)) {
                    result.set(result.size()-1,new T(K.SYMBOL,spelling,previous.line(),previous.column(),token.endLine(),token.endColumn()));
                    continue;
                }
            }
            result.add(token);
        }
        return List.copyOf(result);
    }

    private static String sha256(String source) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
