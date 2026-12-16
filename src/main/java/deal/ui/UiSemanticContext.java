package deal.ui;

import deal.amend.*;
import deal.ast.*;
import deal.checker.Symbol;
import deal.types.Type;
import java.nio.file.Path;
import java.util.*;

/** UI syntax adapter. All type selection and branch refinement is checked by DEAL. */
final class UiSemanticContext {
    private final SourceSnapshot source;
    private final SourceAnalysis.PreparedFragments fragments;
    private record ExpressionKey(UiModel.Expr expression, Map<String,UiModel.TypeRef> scope, Map<String,UiModel.Token> tokens) {}
    private record BranchKey(ExpressionKey expression, boolean matching) {}
    private final Map<ExpressionKey,UiModel.TypeRef> expressionTypes = new HashMap<>();
    private final Map<BranchKey,Map<String,UiModel.TypeRef>> refinements = new HashMap<>();
    private final String module;
    private final Map<String,String> names = new LinkedHashMap<>();
    private final Map<deal.identity.CanonicalClassIdentity,String> displayNames = new HashMap<>();
    private final Map<String,Type> types = new HashMap<>();
    private record ContextualKey(String text,Type expected,Map<String,Type> variables) {}
    private final Set<ContextualKey> admitted=new HashSet<>();
    UiSemanticContext(SourceSnapshot base, Path file, Map<String,String> aliases,
            Map<String,UiModel.PackClass> packs) {
        module = file.toAbsolutePath().normalize().toString();
        aliases.forEach((key,value) -> names.put(key,value));
        var app = base.modules().get(module);
        String ownAlias=UiNominals.alias(file.toAbsolutePath().normalize().toString());
        app.checks().symbolTable().symbols().forEach((name,symbol)-> {
            if(symbol instanceof Symbol.ClassSymbol) names.put(ownAlias+"."+name,name);
        });
        app.checks().symbolTable().symbols().forEach((name,symbol) -> {
            if (symbol instanceof Symbol.ClassSymbol cls) displayNames.put(cls.identity(),name);
            if (symbol instanceof Symbol.ModuleSymbol imported) imported.classSymbols().forEach((className,cls) -> {
                String lexical = UiNominals.alias(imported.importSpan() == null ? className : importPath(app.ast(), imported.name()), file) + "." + className;
                names.put(lexical, imported.name()+"."+className);
                displayNames.putIfAbsent(cls.identity(),lexical);
            });
        });
        var texts = new LinkedHashMap<String,String>(); base.modules().forEach((key,value) -> texts.put(key,value.source()));
        StringBuilder addition = new StringBuilder();
        String prefix = "UiChecked"; while (app.source().contains(prefix)) prefix += "_";
        names.put("Action", prefix+"Action");
        int index=0;
        for (String name : packs.keySet()) names.put(name,prefix+"Pack"+(index++));
        StringBuilder imports = new StringBuilder();
        for (String provider : base.modules().keySet()) if (!provider.equals(module)) {
            String specifier=provider.endsWith(".d.deal")?provider.substring(0,provider.length()-7):provider.substring(0,provider.length()-5);
            if(specifier.startsWith("."))specifier=file.toAbsolutePath().normalize().getParent().resolve(specifier).normalize().toString();
            String alias=UiNominals.alias(specifier.startsWith("/") ? specifier+".deal" : specifier);
            imports.append("\nimport * as ").append(alias).append(" from ").append(quote(specifier)).append(";\n");
            String originalSpecifier=specifier;
            String originalAlias=UiNominals.alias(originalSpecifier.startsWith("/") ? originalSpecifier+".deal" : originalSpecifier,file);
            String declaredAlias=alias;
            base.modules().get(provider).checks().symbolTable().symbols().forEach((name,symbol)-> {
                if(symbol instanceof Symbol.ClassSymbol cls) {
                    names.putIfAbsent(alias+"."+name,alias+"."+name);
                    names.putIfAbsent(originalAlias+"."+name,declaredAlias+"."+name);
                    displayNames.putIfAbsent(cls.identity(),alias+"."+name);
                }
            });
        }
        addition.append("\nclass ").append(names.get("Action")).append(" {}\n");
        for (var entry : packs.entrySet()) {
            addition.append("class ").append(names.get(entry.getKey())).append(" {\n");
            String namespace=entry.getKey().substring(0,entry.getKey().lastIndexOf('.')+1);
            for (var field : entry.getValue().fields()) {
                var ref = field.type();
                String text = ref.sourceType(UiTypes.rename(ref.name(), n -> spelling(names.containsKey(n) ? n : names.containsKey(namespace+n) ? namespace+n : n)));
                addition.append(field.name()).append(field.optional()?"?":"").append(": ").append(text).append(";\n");
            }
            addition.append("}\n");
        }
        // Views can name application types, but cannot execute application declarations.
        // Keep the module key and imports so the checker retains nominal identity.
        texts.put(module,imports+typeEnvironment(app.ast())+addition);
        source=SourceAnalysis.check(texts,UiCheckedSource.CLOSED);
        valid(source,new UiModel.Span(file,1,1));
        fragments=SourceAnalysis.prepareFragments(source,module);
        source.modules().get(module).checks().symbolTable().symbols().forEach((name,symbol) -> {
            if(symbol instanceof Symbol.ClassSymbol cls) {
                String display=names.entrySet().stream().filter(e->e.getValue().equals(name)).map(Map.Entry::getKey).findFirst().orElse(name);
                displayNames.putIfAbsent(cls.identity(),display);
            }
        });
    }
    static String typeEnvironment(ProgramNode program) {
        var declarations=program.statements().stream().filter(statement ->
            statement instanceof ImportDeclaration || statement instanceof ClassDeclaration
                || statement instanceof ExportDeclaration exported && exported.declaration() instanceof ClassDeclaration).toList();
        return SourcePrinter.print(new ProgramNode(program.span(),declarations)).source();
    }
    private static String importPath(ProgramNode program,String alias) {
        for(var statement:program.statements()) if(statement instanceof ImportDeclaration imported && imported.alias().equals(alias))return imported.modulePath();
        throw new IllegalArgumentException("Missing checked import");
    }
    private String spelling(String name) {
        String result=name;
        var seen=new HashSet<String>();
        while(names.containsKey(result)&&seen.add(result))result=names.get(result);
        return result;
    }
    Type core(UiModel.TypeRef ref) {
        String text=ref.sourceType(UiTypes.rename(ref.name(),this::spelling));
        return types.computeIfAbsent(text,key -> {
            var checked=fragments.check(new FragmentInput("ui-type",key,FragmentKind.TYPE,Optional.empty()),Map.of(),false);
            valid(checked.snapshot(),new UiModel.Span(Path.of("ui-type"),1,1));
            Object node=checked.snapshot().node(checked.root().orElseThrow());
            return checked.snapshot().modules().get(module).checks().selections().annotations().get(node);
        });
    }
    UiModel.DealClass declaration(UiModel.TypeRef ref) {
        Type type=core(ref);
        if(!(type instanceof Type.Class cls))return null;
        var declaration=classDeclaration(cls);
        var fields=new LinkedHashMap<String,UiModel.Field>();
        for(var field:declaration.symbol().fields()) {
            Type checked=declaration.module().checks().selections().annotations().get(field.type());
            if(checked==null)throw new IllegalStateException("Missing checked field annotation");
            fields.put(field.name(),new UiModel.Field(field.name(),project(checked),null,
                new UiModel.Span(Path.of(field.span().file()),field.span().startLine(),field.span().startColumn()),field.optional()));
        }
        return new UiModel.DealClass(cls.name(),fields,true);
    }
    private record ClassDeclarationFact(Symbol.ClassSymbol symbol, SourceModule module) {}
    private ClassDeclarationFact classDeclaration(Type.Class cls) {
        for(var unit:source.modules().values())for(var symbol:unit.checks().symbolTable().symbols().values())
            if(symbol instanceof Symbol.ClassSymbol selected && selected.identity().equals(cls.identity()))
                return new ClassDeclarationFact(selected,unit);
        throw new IllegalStateException("Missing checked defining provider");
    }
    private Map<String,UiModel.TypeRef> canonicalScope(Map<String,UiModel.TypeRef> scope) {
        var result=new LinkedHashMap<String,UiModel.TypeRef>();
        scope.forEach((name,ref)->result.put(name,project(core(ref))));
        return Map.copyOf(result);
    }
    UiModel.TypeRef recordedType(UiModel.Expr expression,Map<String,UiModel.TypeRef> scope,Map<String,UiModel.Token> tokens) {
        var result=expressionTypes.get(new ExpressionKey(expression,canonicalScope(scope),Map.copyOf(tokens)));
        if(result==null)throw new IllegalStateException("Expression was not checked before generation: "+expression);
        return result;
    }
    Map<String,UiModel.TypeRef> recordedBranch(UiModel.Expr expression,boolean matching,Map<String,UiModel.TypeRef> scope,Map<String,UiModel.Token> tokens) {
        var result=refinements.get(new BranchKey(new ExpressionKey(expression,canonicalScope(scope),Map.copyOf(tokens)),matching));
        if(result==null)throw new IllegalStateException("Branch was not checked before generation");
        return result;
    }
    UiModel.TypeRef project(Type type) {
        if(type instanceof Type.Array array)return project(array.element()).arrayOf(array.readonly());
        if(type instanceof Type.Nullable nullable)return project(nullable.inner()).withOptional(nullable.admitsNull()).withUndefined(nullable.admitsUndefined());
        if(type instanceof Type.Class cls)return new UiModel.TypeRef(displayNames.getOrDefault(cls.identity(),cls.name()),false,false);
        if(type instanceof Type.Func function) {
            var params=new ArrayList<String>();
            for(int i=0;i<function.paramTypes().size();i++) {var ref=project(function.paramTypes().get(i));params.add("p"+i+": "+ref.sourceType(ref.name()));}
            var ref=project(function.returnType());
            return new UiModel.TypeRef("("+String.join(", ",params)+") => "+(function.isAsync()?"Promise<":"")+ref.sourceType(ref.name())+(function.isAsync()?">":""),false,false);
        }
        return UiTypes.project(UiTypes.parse(deal.semantic.CanonicalTypeText.render(type)));
    }
    UiModel.TypeRef type(UiModel.Expr expression,Map<String,UiModel.TypeRef> scope,Map<String,UiModel.Token> tokens) {
        var key=new ExpressionKey(expression,canonicalScope(scope),Map.copyOf(tokens));
        return expressionTypes.computeIfAbsent(key,unused -> checkExpression(expression,scope,tokens));
    }
    private UiModel.TypeRef checkExpression(UiModel.Expr expression,Map<String,UiModel.TypeRef> scope,Map<String,UiModel.Token> tokens) {
        if(expression instanceof UiModel.PathExpr path && tokens.containsKey(String.join(".",path.parts())))return tokens.get(String.join(".",path.parts())).type();
        var variables=new LinkedHashMap<String,Type>();
        scope.forEach((name,type)->{if(!name.contains("."))variables.put(name,core(type));});
        String text=expression(expression,scope,tokens);
        var checked=fragments.check(new FragmentInput(expression.span().file().toString(),text,FragmentKind.EXPRESSION,Optional.empty()),variables,false);
        expressionValid(checked.snapshot(),expression);
        @SuppressWarnings("unchecked") var root=(NodeRef<ExpressionNode>)checked.root().orElseThrow();
        var snapshot=checked.snapshot();
        validatePresence(expression,snapshot.node(root),snapshot.modules().get(module).checks().typeMap());
        return project(snapshot.type(root));
    }
    // Pair UI operators with their checked DEAL projection. In particular, use
    // the receiver type at each has site, after DEAL's short-circuit refinements.
    private void validatePresence(UiModel.Expr expression,ExpressionNode checked,Map<ExpressionNode,Type> types) {
        if(expression instanceof UiModel.Has has) {
            var presence=(HasExpr)checked;
            Type receiver=types.get(presence.object());
            if(receiver instanceof Type.Table)return;
            if(receiver instanceof Type.Class cls && classDeclaration(cls).symbol().fields().stream()
                    .anyMatch(field->field.name().equals(presence.field()) && field.optional()))return;
            throw presenceError(has,"has requires an optional final field");
        } else if(expression instanceof UiModel.Unary unary) {
            validatePresence(unary.operand(),((UnaryExpr)checked).expr(),types);
        } else if(expression instanceof UiModel.Binary binary) {
            var operation=(BinaryExpr)checked;
            validatePresence(binary.left(),operation.left(),types);
            validatePresence(binary.right(),operation.right(),types);
        }
    }
    private static UiDiagnostic presenceError(UiModel.Has has,String message) {
        var span=has.span();
        return new UiDiagnostic("UI2017",message,span.file(),span.line(),span.column(),span.endLine(),span.endColumn(),"", "");
    }
    void construction(Map<String,UiModel.Expr> fields,UiModel.TypeRef expected,Map<String,UiModel.TypeRef> scope,Map<String,UiModel.Token> tokens,UiModel.Span span,String code) {
        var variables=new LinkedHashMap<String,Type>();
        scope.forEach((name,type)->{if(!name.contains("."))variables.put(name,core(type));});
        String text="{"+String.join(", ",fields.entrySet().stream().map(e->quote(e.getKey())+": "+expression(e.getValue(),scope,tokens)).toList())+"}";
        contextual(text,core(expected),variables,span,code);
    }
    void defaultValue(UiModel.Expr value,UiModel.TypeRef expected,String namespace,Map<String,UiModel.Token> tokens) {
        var variables=new LinkedHashMap<String,Type>();
        String text=defaultExpression(value,namespace,tokens,variables);
        var ref=UiNominals.rename(expected,name->names.containsKey(namespace+name)?namespace+name:name);
        contextual(text,core(ref),variables,value.span(),"UI2026");
    }
    private String defaultExpression(UiModel.Expr value,String namespace,Map<String,UiModel.Token> tokens,Map<String,Type> variables) {
        if(value instanceof UiModel.PathExpr path) {
            String key=String.join(".",path.parts());
            if(!tokens.containsKey(key))key=namespace+key;
            var token=tokens.get(key);
            if(token==null)throw new UiDiagnostic("UI2026","Pack-default name must resolve to token",value.span().file(),value.span().line(),value.span().column());
            String variable="uiToken"+variables.size();variables.put(variable,core(token.type()));return variable;
        }
        if(value instanceof UiModel.Literal literal) {
            if(literal.value() instanceof List<?> elements)return "["+String.join(", ",elements.stream().map(e->defaultExpression((UiModel.Expr)e,namespace,tokens,variables)).toList())+"]";
            if(literal.value() instanceof Map<?,?> fields)return "{"+String.join(", ",fields.entrySet().stream().map(e->quote((String)e.getKey())+": "+defaultExpression((UiModel.Expr)e.getValue(),namespace,tokens,variables)).toList())+"}";
            return expression(value,Map.of(),Map.of());
        }
        if(value instanceof UiModel.Unary unary && unary.operator().equals("-"))return "-("+defaultExpression(unary.operand(),namespace,tokens,variables)+")";
        throw new UiDiagnostic("UI2026","Invalid pack default expression",value.span().file(),value.span().line(),value.span().column());
    }
    private void contextual(String text,Type expected,Map<String,Type> variables,UiModel.Span span,String code) {
        // Successful checks depend only on this frozen environment, the typed
        // inputs and expression. Rejections still belong to the actual use site.
        var key=new ContextualKey(text,expected,Map.copyOf(variables));
        if(admitted.contains(key))return;
        var checked=fragments.check(new FragmentInput(span.file().toString(),text,FragmentKind.EXPRESSION,Optional.of(expected)),variables,false);
        var error=checked.snapshot().diagnostics().stream().filter(d->d.severity().equals("error")).findFirst();
        if(error.isPresent()) {
            var diagnostic=error.orElseThrow();
            String mapped=code.equals("UI2030") && !Set.of("E4001","E4002").contains(diagnostic.code())?"UI2031":code;
            throw new UiDiagnostic(mapped,diagnostic.message(),span.file(),span.line(),span.column(),span.endLine(),span.endColumn(),diagnostic.facts().expected(),diagnostic.facts().actual()).withFacts(diagnostic.facts());
        }
        admitted.add(key);
    }
    private static void expressionValid(SourceSnapshot snapshot,UiModel.Expr expression) {
        var error=snapshot.diagnostics().stream().filter(d->d.severity().equals("error")).findFirst();
        if(error.isPresent() && expression instanceof UiModel.Binary binary && error.get().facts().operator()!=null) {
            var diagnostic=error.orElseThrow();var context=diagnostic.facts().operator();
            var operands=context.operands();
            if(operands.size()==2) {
                String left=operands.get(0).type(),right=operands.get(1).type();
                boolean logical=diagnostic.facts().reason().equals("operator.logical.operands");
                boolean arithmetic=diagnostic.facts().reason().equals("operator.arithmetic.operands");
                String expected=logical?"boolean":arithmetic?"number":left;
                UiModel.Expr at=logical||arithmetic ? (!left.equals(expected)?binary.left():binary.right()) : binary.right();
                String actual=at==binary.left()?left:right;
                var span=at.span();
                throw new UiDiagnostic(logical||arithmetic?"UI2032":"UI2020",diagnostic.message()+(logical||arithmetic?"":"; DEAL performs no implicit coercion"),span.file(),span.line(),span.column(),span.endLine(),span.endColumn(),expected,actual);
            }
        }
        valid(snapshot,expression.span());
    }
    private static void valid(SourceSnapshot snapshot,UiModel.Span span) {
        var errors=snapshot.diagnostics().stream().filter(d->d.severity().equals("error")).toList();
        if(!errors.isEmpty()) {
            var error=errors.getFirst();
            String code=switch(error.code()) {
                case "E3006", "E3007", "E3010" -> "UI2020";
                case "E3003" -> error.facts().reason().equals("access.unsupported-member") ? "UI2023" : "UI2022";
                case "E3004" -> "UI2025";
                case "E2004", "E4002" -> "UI2024";
                case "E3005" -> "UI1007";
                default -> error.code();
            };
            throw new UiDiagnostic(code,error.message(),span.file(),span.line(),span.column(),span.endLine(),span.endColumn(),error.facts().expected(),error.facts().actual()).withFacts(error.facts());
        }
    }
    Map<String,UiModel.TypeRef> branch(UiModel.Expr condition,boolean matching,Map<String,UiModel.TypeRef> scope,Map<String,UiModel.Token> tokens) {
        var key=new BranchKey(new ExpressionKey(condition,canonicalScope(scope),Map.copyOf(tokens)),matching);
        return refinements.computeIfAbsent(key,unused -> checkBranch(condition,matching,scope,tokens));
    }
    private Map<String,UiModel.TypeRef> checkBranch(UiModel.Expr condition,boolean matching,Map<String,UiModel.TypeRef> scope,Map<String,UiModel.Token> tokens) {
        var paths=new LinkedHashMap<String,UiModel.TypeRef>(scope);
        scope.forEach((name,type)->{
            if(name.contains(".")||type.array()||type.nullish())return;
            if(core(type) instanceof Type.Class) {
                var cls=declaration(type);
                cls.fields().forEach((field,value)->paths.putIfAbsent(name+"."+field,value.type()));
            }
        });
        var variables=new LinkedHashMap<String,Type>(); scope.forEach((name,type)->{if(!name.contains("."))variables.put(name,core(type));});
        var keys=new ArrayList<>(paths.keySet());
        StringBuilder body=new StringBuilder("if (").append(matching?"":"!(").append(expression(condition,scope,tokens)).append(matching ? ") {\n" : ")) {\n");
        for(int i=0;i<keys.size();i++)body.append("let uiProbe").append(i).append(" = ").append(path(keys.get(i),scope)).append(";\n");
        body.append("}\n");
        var checked=fragments.check(new FragmentInput("ui-branch",body.toString(),FragmentKind.STATEMENTS,Optional.empty()),variables,false);
        valid(checked.snapshot(),condition.span());
        var result=new LinkedHashMap<>(scope);
        var block=(Block)checked.snapshot().node(checked.root().orElseThrow());
        var selected=((IfStatement)block.statements().getFirst()).thenBlock();
        for(var statement:selected.statements())if(statement instanceof VariableDeclaration variable && variable.name().startsWith("uiProbe")) {
            int i=Integer.parseInt(variable.name().substring(7));
            var value=variable.initializer();
            result.put(keys.get(i),project(checked.snapshot().modules().get(module).checks().typeMap().get(value)));
        }
        return Collections.unmodifiableMap(result);
    }
    static Map<String,UiModel.TypeRef> shadow(Map<String,UiModel.TypeRef> scope,String name,UiModel.TypeRef type) {
        var result=new LinkedHashMap<>(scope);result.keySet().removeIf(key->key.equals(name)||key.startsWith(name+"."));result.put(name,type);return result;
    }
    private String path(String key,Map<String,UiModel.TypeRef> scope) {
        String result="";String prefix="";
        String[] parts=key.split("\\.");
        for(int i=0;i<parts.length;i++) {
            prefix+=(i==0?"":".")+parts[i];result+=(i==0?"":".")+parts[i];
            if(i>0&&scope.containsKey(prefix)) {
                var type=scope.get(prefix);result="("+result+" as "+type.sourceType(UiTypes.rename(type.name(),this::spelling))+")";
            }
        }
        return result;
    }
    String expression(UiModel.Expr expr,Map<String,UiModel.TypeRef> scope,Map<String,UiModel.Token> tokens) {
        return printExpression(expressionNode(expr,scope,tokens));
    }
    private ExpressionNode expressionNode(UiModel.Expr expr,Map<String,UiModel.TypeRef> scope,Map<String,UiModel.Token> tokens) {
        Span span=Span.synthetic("ui-expression");
        if(expr instanceof UiModel.PathExpr p) {
            String key=String.join(".",p.parts());var token=tokens.get(key);
            if(token!=null) {
                String namespace=key.substring(0,key.lastIndexOf('.')+1);
                var localTokens=new LinkedHashMap<>(tokens);
                tokens.forEach((name,value)-> { if(name.startsWith(namespace))localTokens.put(name.substring(namespace.length()),value); });
                return expressionNode(token.value(),scope,localTokens);
            }
            return pathNode(p.parts(),scope);
        }
        if(expr instanceof UiModel.Literal literal) {
            Object value=literal.value();
            if(value instanceof List<?> elements)return new ArrayLiteralExpr(span,elements.stream().map(e->expressionNode((UiModel.Expr)e,scope,tokens)).toList());
            if(value instanceof Map<?,?> fields)return new ObjectLiteralExpr(span,fields.entrySet().stream().map(e->new Property(span,(String)e.getKey(),expressionNode((UiModel.Expr)e.getValue(),scope,tokens))).toList());
            LiteralValue leaf=value==null?new LiteralValue.NullLiteral():value instanceof String text?new LiteralValue.StringLiteral(text):value instanceof Boolean flag?new LiteralValue.BooleanLiteral(flag):new LiteralValue.NumberLiteral(((Number)value).doubleValue());
            return new LiteralExpr(span,leaf);
        }
        if(expr instanceof UiModel.Unary unary)return new UnaryExpr(span,switch(unary.operator()) {
            case "!" -> UnaryOp.NOT; case "-" -> UnaryOp.NEG;
            default -> throw new IllegalArgumentException("Unsupported UI unary operator: "+unary.operator());
        },expressionNode(unary.operand(),scope,tokens));
        if(expr instanceof UiModel.Binary binary)return new BinaryExpr(span,expressionNode(binary.left(),scope,tokens),switch(binary.operator()) {
            case "+" -> BinaryOp.ADD; case "-" -> BinaryOp.SUB; case "*" -> BinaryOp.MUL; case "/" -> BinaryOp.DIV; case "%" -> BinaryOp.REM; case "**" -> BinaryOp.POW;
            case "===" -> BinaryOp.EQ; case "!==" -> BinaryOp.NEQ; case "<" -> BinaryOp.LT; case "<=" -> BinaryOp.LTE; case ">" -> BinaryOp.GT; case ">=" -> BinaryOp.GTE;
            case "&&" -> BinaryOp.AND; case "||" -> BinaryOp.OR; case "??" -> BinaryOp.COALESCE;
            default -> throw new IllegalArgumentException("Unsupported UI binary operator: "+binary.operator());
        },expressionNode(binary.right(),scope,tokens));
        if(expr instanceof UiModel.Has has) {
            var parts=has.path().parts();
            if(parts.size()<2)throw presenceError(has,"has requires an optional final field, not a parameter");
            return new CallExpr(span,new MemberAccessExpr(span,new IdentifierExpr(span,"Object"),"hasOwn"),List.of(pathNode(parts.subList(0,parts.size()-1),scope),new LiteralExpr(span,new LiteralValue.StringLiteral(parts.getLast()))));
        }
        throw new IllegalArgumentException("UI actions require event context");
    }
    private ExpressionNode pathNode(List<String> parts,Map<String,UiModel.TypeRef> scope) {
        Span span=Span.synthetic("ui-expression");
        ExpressionNode result=new IdentifierExpr(span,parts.getFirst());
        String prefix=parts.getFirst();
        for(int i=1;i<parts.size();i++) {
            prefix+="."+parts.get(i);
            result=new MemberAccessExpr(span,result,parts.get(i));
            if(scope.containsKey(prefix)) {
                var type=scope.get(prefix);
                result=new AssertionExpr(span,result,UiTypes.parse(type.sourceType(UiTypes.rename(type.name(),this::spelling))));
            }
        }
        return result;
    }
    private static String printExpression(ExpressionNode expression) {
        return SourcePrinter.print(new ProgramNode(expression.span(),List.of(new ExpressionStatement(expression.span(),expression)))).source().trim().replaceFirst(";$","");
    }
    static String quote(String text) {
        return SourcePrinter.print(new ProgramNode(Span.synthetic("ui-string"),List.of(new ExpressionStatement(Span.synthetic("ui-string"),new LiteralExpr(Span.synthetic("ui-string"),new LiteralValue.StringLiteral(text)))))).source().trim().replaceFirst(";$","");
    }
}
