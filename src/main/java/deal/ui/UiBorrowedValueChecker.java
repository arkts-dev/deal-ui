package deal.ui;

import deal.ast.ArrayLiteralExpr;
import deal.ast.ArrayType;
import deal.ast.AssignmentExpr;
import deal.ast.AwaitExpression;
import deal.ast.BinaryExpr;
import deal.ast.Block;
import deal.ast.CallExpr;
import deal.ast.ClassDeclaration;
import deal.ast.DeleteStatement;
import deal.ast.Either;
import deal.ast.ExpressionNode;
import deal.ast.ExpressionStatement;
import deal.ast.ForOfStatement;
import deal.ast.FunctionDeclaration;
import deal.ast.FunctionExpr;
import deal.ast.FunctionType;
import deal.ast.HasExpr;
import deal.ast.IdentifierExpr;
import deal.ast.IfStatement;
import deal.ast.IndexExpr;
import deal.ast.LiteralExpr;
import deal.ast.MemberAccessExpr;
import deal.ast.NamedType;
import deal.ast.NullableType;
import deal.ast.ObjectLiteralExpr;
import deal.ast.Parameter;
import deal.ast.QualifiedType;
import deal.ast.ReturnStatement;
import deal.ast.Span;
import deal.ast.StatementNode;
import deal.ast.TemplateLiteralExpr;
import deal.ast.ThrowStatement;
import deal.ast.TryStatement;
import deal.ast.TypeNode;
import deal.ast.UnaryExpr;
import deal.ast.VariableDeclaration;
import deal.ast.WhileStatement;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Enforces the immutable-borrow contract at Deal UI handler boundaries. */
final class UiBorrowedValueChecker {
    private record Shape(String name, int dimensions, boolean unknown) {
        boolean reference(Map<String, ClassDeclaration> classes) {
            return unknown || dimensions > 0 || classes.containsKey(simple(name)) || (name.equals("Record<string, unknown>") || name.equals("Record<string, string>")) || name.equals("unknown") || name.equals("function");
        }
    }

    private record Origin(Set<Integer> direct, Set<Integer> nested, Set<Integer> projected) {
        Origin(Set<Integer> direct, Set<Integer> nested) { this(direct, nested, Set.of()); }
        private static final Origin NONE = new Origin(Set.of(), Set.of());
        static Origin borrowed(int parameter) { return new Origin(Set.of(parameter), Set.of(parameter)); }
        Set<Integer> all() { Set<Integer> result = new LinkedHashSet<>(direct); result.addAll(nested); return result; }
        Origin merge(Origin other) { return new Origin(union(direct, other.direct), union(nested, other.nested), union(projected, other.projected)); }
        Origin member(boolean reference) { return reference ? new Origin(all(), all(), all()) : NONE; }
        Origin element(boolean reference) { return reference ? new Origin(direct.isEmpty() ? nested : direct, nested, all()) : NONE; }
        private static Set<Integer> union(Set<Integer> left, Set<Integer> right) {
            Set<Integer> result = new LinkedHashSet<>(left);
            result.addAll(right);
            return Set.copyOf(result);
        }
    }

    private record Violation(String code, String message, Span span) {}
    private record Summary(Map<Integer, Violation> parameters, Origin returned) {
        static Summary empty() { return new Summary(Map.of(), Origin.NONE); }
    }

    private final Path file;
    private final Map<String, ClassDeclaration> classes;
    private final Map<String, FunctionDeclaration> functions;

    UiBorrowedValueChecker(Path file, Map<String, ClassDeclaration> classes,
                           Map<String, FunctionDeclaration> functions) {
        this.file = file;
        this.classes = Map.copyOf(classes);
        this.functions = Map.copyOf(functions);
    }

    void check(Set<String> handlerNames) {
        Map<String, Summary> summaries = new LinkedHashMap<>();
        for (FunctionDeclaration function : functions.values()) summaries.put(function.name(), initialSummary(function));
        boolean changed;
        do {
            changed = false;
            for (FunctionDeclaration function : functions.values()) {
                Summary next = analyze(function, summaries);
                Summary previous = summaries.get(function.name());
                if (!previous.parameters().keySet().equals(next.parameters().keySet()) || !previous.returned().equals(next.returned())) {
                    summaries.put(function.name(), next);
                    changed = true;
                }
            }
        } while (changed);

        for (String name : handlerNames) {
            FunctionDeclaration function = functions.get(name);
            Summary summary = summaries.get(name);
            if (function == null || summary == null) continue;
            for (int parameter : List.of(0, 1)) {
                Violation violation = summary.parameters().get(parameter);
                if (violation == null) continue;
                String parameterName = function.params().get(parameter).name();
                throw new UiDiagnostic(violation.code(), "UI handler parameter '" + parameterName + "' is borrowed immutable: " + violation.message(),
                    file, violation.span().startLine(), violation.span().startColumn());
            }
        }
    }

    private Summary initialSummary(FunctionDeclaration function) {
        if (!function.isExternal()) return Summary.empty();
        Map<Integer, Violation> result = new LinkedHashMap<>();
        for (int index = 0; index < function.params().size(); index++) {
            if (shape(function.params().get(index).type()).reference(classes)) {
                result.put(index, new Violation("UI2051", "value escapes to an external function", function.span()));
            }
        }
        Origin returned = Origin.NONE;
        if (shape(function.returnType()).reference(classes)) {
            for (int index = 0; index < function.params().size(); index++) {
                if (shape(function.params().get(index).type()).reference(classes)) returned = returned.merge(Origin.borrowed(index));
            }
        }
        return new Summary(Map.copyOf(result), returned);
    }

    private Summary analyze(FunctionDeclaration function, Map<String, Summary> summaries) {
        if (function.isExternal()) return initialSummary(function);
        Analyzer analyzer = new Analyzer(function, summaries);
        analyzer.block(function.body());
        return new Summary(Map.copyOf(analyzer.violations), analyzer.returned);
    }

    private final class Analyzer {
        private final Map<String, Summary> summaries;
        private final Map<String, Origin> origins = new LinkedHashMap<>();
        private final Map<String, Shape> shapes = new LinkedHashMap<>();
        private final Map<Integer, Violation> violations = new LinkedHashMap<>();
        private Origin returned = Origin.NONE;

        Analyzer(FunctionDeclaration function, Map<String, Summary> summaries) {
            this.summaries = summaries;
            for (int index = 0; index < function.params().size(); index++) {
                Parameter parameter = function.params().get(index);
                Shape parameterShape = shape(parameter.type());
                shapes.put(parameter.name(), parameterShape);
                origins.put(parameter.name(), parameterShape.reference(classes) ? Origin.borrowed(index) : Origin.NONE);
            }
        }

        private Analyzer(Analyzer source) {
            summaries = source.summaries;
            origins.putAll(source.origins);
            shapes.putAll(source.shapes);
            violations.putAll(source.violations);
            returned = source.returned;
        }

        void block(Block block) {
            for (StatementNode statement : block.statements()) statement(statement);
        }

        private void statement(StatementNode statement) {
            if (statement instanceof VariableDeclaration variable) {
                expression(variable.initializer());
                origins.put(variable.name(), origin(variable.initializer()));
                shapes.put(variable.name(), variable.typeAnnotation().map(UiBorrowedValueChecker.this::shape).orElseGet(() -> expressionShape(variable.initializer())));
            } else if (statement instanceof ExpressionStatement expression) {
                expression(expression.expr());
            } else if (statement instanceof ReturnStatement returned) {
                returned.expr().ifPresent(value -> { expression(value); this.returned = this.returned.merge(origin(value)); });
            } else if (statement instanceof IfStatement conditional) {
                expression(conditional.condition());
                Analyzer yes = new Analyzer(this);
                yes.block(conditional.thenBlock());
                Analyzer no = new Analyzer(this);
                conditional.elseBranch().ifPresent(branch -> {
                    if (branch instanceof Either.Left<IfStatement, Block> left) no.statement(left.value());
                    else no.block(((Either.Right<IfStatement, Block>) branch).value());
                });
                merge(yes);
                merge(no);
            } else if (statement instanceof WhileStatement loop) {
                loopFixedPoint(body -> {
                    body.expression(loop.condition());
                    body.block(loop.body());
                });
            } else if (statement instanceof deal.ast.ForStatement loop) {
                Analyzer body = new Analyzer(this);
                if (loop.initializer()!=null) body.statement(loop.initializer());
                body.loopFixedPoint(iteration -> {
                    iteration.expression(loop.condition());
                    iteration.block(loop.body());
                    iteration.expression(loop.update());
                });
                merge(body);
            } else if (statement instanceof ForOfStatement loop) {
                expression(loop.iterable());
                Analyzer body = new Analyzer(this);
                Shape iterableShape = expressionShape(loop.iterable());
                Shape itemShape = iterableShape.dimensions() > 0
                    ? new Shape(iterableShape.name(), iterableShape.dimensions() - 1, iterableShape.unknown())
                    : new Shape("string", 0, false);
                body.shapes.put(loop.varName(), itemShape);
                body.origins.put(loop.varName(), origin(loop.iterable()).element(itemShape.reference(classes)));
                body.loopFixedPoint(iteration -> iteration.block(loop.body()));
                merge(body);
            } else if (statement instanceof DeleteStatement deleted) {
                mutate(deleted.target(), deleted.span(), "deletes through a borrowed value");
                expression(deleted.target());
            } else if (statement instanceof TryStatement attempt) {
                Analyzer tried = new Analyzer(this);
                tried.block(attempt.tryBlock());
                Analyzer caught = new Analyzer(this);
                caught.origins.put(attempt.catchVar(), Origin.NONE);
                caught.shapes.put(attempt.catchVar(), new Shape("string", 0, false));
                caught.block(attempt.catchBlock());
                merge(tried);
                merge(caught);
            } else if (statement instanceof ThrowStatement thrown) {
                expression(thrown.expr());
            } else if (statement instanceof Block nested) {
                block(nested);
            }
        }

        private void expression(ExpressionNode expression) {
            if (expression instanceof AssignmentExpr assignment) {
                assignment(assignment);
            } else if (expression instanceof deal.ast.ConditionalExpr conditional) {
                expression(conditional.condition());
                Analyzer yes = new Analyzer(this);
                yes.expression(conditional.consequent());
                Analyzer no = new Analyzer(this);
                no.expression(conditional.alternate());
                merge(yes);
                merge(no);
            } else if (expression instanceof deal.ast.OptionalChainExpr chain) {
                expression(chain.expression());
            } else if (expression instanceof deal.ast.OptionalGuardExpr guard) {
                expression(guard.value());
            } else if (expression instanceof deal.ast.InstanceofExpr test) {
                expression(test.value());
            } else if (expression instanceof BinaryExpr binary) {
                expression(binary.left());
                expression(binary.right());
            } else if (expression instanceof UnaryExpr unary) {
                expression(unary.expr());
            } else if (expression instanceof deal.ast.AssertionExpr assertion) {
                expression(assertion.value());
            } else if (expression instanceof CallExpr call) {
                expression(call.callee());
                for (ExpressionNode argument : call.args()) expression(argument);
                call(call);
            } else if (expression instanceof MemberAccessExpr member) {
                expression(member.object());
            } else if (expression instanceof IndexExpr index) {
                expression(index.array());
                expression(index.index());
            } else if (expression instanceof ArrayLiteralExpr array) {
                array.elements().forEach(this::expression);
            } else if (expression instanceof ObjectLiteralExpr object) {
                object.properties().forEach(property -> expression(property.value()));
            } else if (expression instanceof FunctionExpr function) {
                Analyzer nested = new Analyzer(this);
                for (Parameter parameter : function.params()) {
                    nested.origins.put(parameter.name(), Origin.NONE);
                    nested.shapes.put(parameter.name(), shape(parameter.type()));
                }
                nested.block(function.body());
                merge(nested);
            } else if (expression instanceof HasExpr has) {
                expression(has.object());
            } else if (expression instanceof TemplateLiteralExpr template) {
                template.parts().forEach(this::expression);
            } else if (expression instanceof AwaitExpression awaited) {
                expression(awaited.callee());
            }
        }

        private void assignment(AssignmentExpr assignment) {
            expression(assignment.value());
            if (assignment.target() instanceof IdentifierExpr identifier) {
                origins.put(identifier.name(), origin(assignment.value()));
                shapes.put(identifier.name(), expressionShape(assignment.value()));
                return;
            }
            mutate(assignment.target(), assignment.span(), "writes through a borrowed value");
            expression(assignment.target());
            ExpressionNode root = assignment.target();
            while (root instanceof MemberAccessExpr || root instanceof IndexExpr) root = root instanceof MemberAccessExpr member ? member.object() : ((IndexExpr) root).array();
            if (root instanceof IdentifierExpr identifier) {
                Origin old = origins.getOrDefault(identifier.name(), Origin.NONE);
                origins.put(identifier.name(), new Origin(old.direct(), Origin.union(old.nested(), origin(assignment.value()).all())));
            }
        }

        private void mutate(ExpressionNode target, Span span, String message) {
            ExpressionNode owner = target instanceof MemberAccessExpr member ? member.object()
                : target instanceof IndexExpr index ? index.array() : null;
            if (owner == null) return;
            for (int parameter : origin(owner).direct()) {
                violations.putIfAbsent(parameter, new Violation("UI2050", message, span));
            }
        }

        private void call(CallExpr call) {
            // Arguments have already been traversed. The closed, unshadowable builtin
            // observes identity only: it neither mutates nor retains a borrowed value.
            if (builtinShape(call) != null) return;
            if (call.callee() instanceof MemberAccessExpr member && expressionShape(member.object()).dimensions() > 0) {
                String method = member.field();
                if (Set.of("push", "pop", "splice").contains(method)) {
                    for (int parameter : origin(member.object()).direct())
                        violations.putIfAbsent(parameter, new Violation("UI2050", "mutates a borrowed array through '" + method + "'", call.span()));
                }
                if (method.equals("push") && member.object() instanceof IdentifierExpr identifier) {
                    Origin old = origins.getOrDefault(identifier.name(), Origin.NONE);
                    for (ExpressionNode argument : call.args()) old = new Origin(old.direct(), Origin.union(old.nested(), origin(argument).all()));
                    origins.put(identifier.name(), old);
                }
                if (Set.of("map", "filter", "find", "findIndex", "some", "every", "toSorted").contains(method)) {
                    for (ExpressionNode callback : call.args()) callback(callback, member.object(), method.equals("toSorted"));
                }
                if (Set.of("push", "pop", "splice", "map", "filter", "find", "findIndex", "some", "every", "toSorted", "slice", "concat", "includes", "indexOf", "join").contains(method)) return;
            }
            String name = calledFunction(call.callee());
            Summary summary = name == null ? null : summaries.get(name);
            if (summary == null) {
                for (ExpressionNode argument : call.args()) {
                    if (!expressionShape(argument).reference(classes)) continue;
                    for (int parameter : origin(argument).all()) {
                        violations.putIfAbsent(parameter, new Violation("UI2051", "value escapes to an unknown or external callee", call.span()));
                    }
                }
                return;
            }
            for (Map.Entry<Integer, Violation> mutation : summary.parameters().entrySet()) {
                if (mutation.getKey() >= call.args().size()) continue;
                for (int parameter : origin(call.args().get(mutation.getKey())).all()) {
                    violations.putIfAbsent(parameter, new Violation("UI2051", "value is passed to helper '" + name + "' which may mutate it", call.span()));
                }
            }
        }

        private void callback(ExpressionNode callback, ExpressionNode receiver, boolean comparator) {
            Origin borrowed = origin(receiver).member(true);
            if (callback instanceof FunctionExpr function) {
                Analyzer nested = new Analyzer(this);
                for (int i = 0; i < function.params().size(); i++) {
                    Parameter parameter = function.params().get(i);
                    nested.shapes.put(parameter.name(), shape(parameter.type()));
                    nested.origins.put(parameter.name(), i == 1 && !comparator ? Origin.NONE : borrowed);
                }
                nested.block(function.body());
                nested.violations.forEach(violations::putIfAbsent);
            } else if (callback instanceof IdentifierExpr identifier && summaries.containsKey(identifier.name())) {
                Summary summary = summaries.get(identifier.name());
                if (summary.parameters().keySet().stream().anyMatch(i -> comparator || i != 1))
                    for (int parameter : borrowed.all()) violations.putIfAbsent(parameter,
                        new Violation("UI2051", "array callback may mutate a borrowed value", callback.span()));
            } else {
                for (int parameter : borrowed.all()) violations.putIfAbsent(parameter,
                    new Violation("UI2051", "borrowed value escapes to an unknown array callback", callback.span()));
            }
        }

        private Origin origin(ExpressionNode expression) {
            Shape resultShape = expressionShape(expression);
            if (expression instanceof IdentifierExpr identifier) return origins.getOrDefault(identifier.name(), Origin.NONE);
            if (expression instanceof MemberAccessExpr member) return origin(member.object()).member(resultShape.reference(classes));
            if (expression instanceof IndexExpr index) return origin(index.array()).element(resultShape.reference(classes));
            if (expression instanceof ArrayLiteralExpr array) {
                Origin result = Origin.NONE;
                for (ExpressionNode element : array.elements()) result = new Origin(Set.of(), result.merge(origin(element)).all());
                return result;
            }
            if (expression instanceof ObjectLiteralExpr object) {
                Origin result = Origin.NONE;
                for (var property : object.properties()) result = new Origin(Set.of(), result.merge(origin(property.value())).all());
                return result;
            }
            if (expression instanceof deal.ast.ConditionalExpr conditional) return origin(conditional.consequent()).merge(origin(conditional.alternate()));
            if (expression instanceof deal.ast.OptionalChainExpr chain) return origin(chain.expression());
            if (expression instanceof deal.ast.OptionalGuardExpr guard) return origin(guard.value());
            if (expression instanceof FunctionExpr function) {
                Analyzer nested = new Analyzer(this);
                nested.returned = Origin.NONE;
                for (Parameter parameter : function.params()) {
                    nested.origins.put(parameter.name(), Origin.NONE);
                    nested.shapes.put(parameter.name(), shape(parameter.type()));
                }
                nested.block(function.body());
                return nested.returned;
            }
            if (expression instanceof deal.ast.AssertionExpr assertion) return origin(assertion.value());
            if (expression instanceof AssignmentExpr assignment) return origin(assignment.value());
            if (expression instanceof BinaryExpr binary) return origin(binary.left()).merge(origin(binary.right()));
            if (expression instanceof UnaryExpr unary) return origin(unary.expr());
            if (expression instanceof CallExpr call) {
                if (!resultShape.reference(classes)) return Origin.NONE;
                String called = calledFunction(call.callee());
                Summary summary = called == null ? null : summaries.get(called);
                Origin result = Origin.NONE;
                if (summary == null) {
                    if (builtinShape(call) != null) return Origin.NONE;
                    result = origin(call.callee());
                    for (ExpressionNode argument : call.args()) result = result.merge(origin(argument));
                    if (call.callee() instanceof MemberAccessExpr member && expressionShape(member.object()).dimensions() > 0) {
                        Origin receiver = origin(member.object());
                        if (Set.of("slice", "concat", "filter", "toSorted", "splice").contains(member.field()))
                            return new Origin(Set.of(), receiver.all()).merge(new Origin(Set.of(), result.all()));
                        if (Set.of("find", "pop").contains(member.field())) return receiver.member(resultShape.reference(classes));
                    }
                    return result;
                }
                for (int index : summary.returned().direct()) {
                    if (index < call.args().size()) {
                        Origin argument = origin(call.args().get(index));
                        result = result.merge(summary.returned().projected().contains(index) ? argument.member(true) : argument);
                    }
                }
                for (int index : summary.returned().nested()) {
                    if (index < call.args().size()) result = new Origin(result.direct(), Origin.union(result.nested(), origin(call.args().get(index)).all()));
                }
                return result;
            }
            if (expression instanceof AwaitExpression awaited) return origin(awaited.callee());
            return Origin.NONE;
        }

        private Shape expressionShape(ExpressionNode expression) {
            if (expression instanceof deal.ast.ConditionalExpr conditional) return expressionShape(conditional.consequent());
            if (expression instanceof deal.ast.OptionalChainExpr chain) return expressionShape(chain.expression());
            if (expression instanceof deal.ast.OptionalGuardExpr guard) return expressionShape(guard.value());
            if (expression instanceof deal.ast.AssertionExpr assertion) return shape(assertion.target());
            if (expression instanceof IdentifierExpr identifier) return shapes.getOrDefault(identifier.name(), unknown());
            if (expression instanceof MemberAccessExpr member) return memberShape(expressionShape(member.object()), member.field());
            if (expression instanceof IndexExpr index) {
                Shape array = expressionShape(index.array());
                return array.dimensions() > 0 ? new Shape(array.name(), array.dimensions() - 1, array.unknown()) : unknown();
            }
            if (expression instanceof CallExpr call) {
                Shape builtin = builtinShape(call);
                if (builtin != null) return builtin;
                if (call.callee() instanceof MemberAccessExpr member) {
                    Shape receiver = expressionShape(member.object());
                    if (receiver.dimensions() > 0) return switch (member.field()) {
                        case "find", "pop" -> new Shape(receiver.name(), receiver.dimensions() - 1, receiver.unknown());
                        case "slice", "concat", "filter", "toSorted", "splice" -> receiver;
                        case "push", "findIndex", "indexOf" -> new Shape("number", 0, false);
                        case "includes", "some", "every" -> new Shape("boolean", 0, false);
                        case "join" -> new Shape("string", 0, false);
                        default -> unknown();
                    };
                }
                String called = calledFunction(call.callee());
                FunctionDeclaration function = called == null ? null : functions.get(called);
                return function == null ? unknown() : shape(function.returnType());
            }
            if (expression instanceof ArrayLiteralExpr array) {
                Shape element = array.elements().isEmpty() ? unknown() : expressionShape(array.elements().get(0));
                return new Shape(element.name(), element.dimensions() + 1, element.unknown());
            }
            if (expression instanceof ObjectLiteralExpr || expression instanceof FunctionExpr) return new Shape("function", 0, true);
            if (expression instanceof LiteralExpr literal) return literalShape(literal);
            if (expression instanceof AssignmentExpr assignment) return expressionShape(assignment.value());
            if (expression instanceof AwaitExpression awaited) return expressionShape(awaited.callee());
            if (expression instanceof BinaryExpr || expression instanceof UnaryExpr || expression instanceof HasExpr || expression instanceof TemplateLiteralExpr) return new Shape("string", 0, false);
            return unknown();
        }

        private void merge(Analyzer branch) {
            returned = returned.merge(branch.returned);
            branch.violations.forEach(violations::putIfAbsent);
            branch.origins.forEach((name, value) -> origins.merge(name, value, Origin::merge));
            branch.shapes.forEach(shapes::putIfAbsent);
        }

        private void loopFixedPoint(java.util.function.Consumer<Analyzer> iteration) {
            Map<String, Origin> before;
            Map<String, Shape> beforeShapes;
            do {
                before = Map.copyOf(origins);
                beforeShapes = Map.copyOf(shapes);
                Analyzer body = new Analyzer(this);
                iteration.accept(body);
                merge(body);
            } while (!before.equals(origins) || !beforeShapes.equals(shapes));
        }
    }

    private Shape memberShape(Shape owner, String fieldName) {
        if (fieldName.equals("length") && (owner.dimensions() > 0 || owner.name().equals("string"))) return new Shape("number", 0, false);
        if (owner.dimensions() > 0 || owner.unknown()) return unknown();
        ClassDeclaration declaration = classes.get(simple(owner.name()));
        if (declaration == null) return unknown();
        return declaration.fields().stream()
            .filter(field -> field.name().equals(fieldName))
            .findFirst()
            .map(field -> shape(field.type()))
            .orElseGet(UiBorrowedValueChecker::unknown);
    }

    private Shape literalShape(LiteralExpr literal) {
        String value = literal.value().getClass().getSimpleName();
        if (value.contains("Boolean")) return new Shape("boolean", 0, false);
        if (value.contains("Number")) return new Shape("number", 0, false);
        if (value.contains("String")) return new Shape("string", 0, false);
        return new Shape("null", 0, false);
    }

    private Shape shape(TypeNode type) {
        if (type instanceof NullableType nullable) return shape(nullable.innerType());
        if (type instanceof ArrayType array) {
            Shape element = shape(array.elementType());
            return new Shape(element.name(), element.dimensions() + 1, element.unknown());
        }
        if (type instanceof NamedType named) return new Shape(named.name(), 0, false);
        if (type instanceof QualifiedType qualified) return new Shape(qualified.moduleName() + "." + qualified.typeName(), 0, false);
        if (type instanceof FunctionType) return new Shape("function", 0, false);
        return unknown();
    }

    /** Closed core builtins only; argument expressions are still traversed before this lookup. */
    private static Shape builtinShape(CallExpr call) {
        if (call.callee() instanceof IdentifierExpr identifier) return switch (identifier.name()) {
            case "String" -> new Shape("string", 0, false);
            case "Number" -> new Shape("number", 0, false);
            default -> null;
        };
        if (!(call.callee() instanceof MemberAccessExpr member) || !(member.object() instanceof IdentifierExpr namespace)) return null;
        return switch (namespace.name() + "." + member.field()) {
            case "Array.isArray", "Number.isFinite", "Number.isNaN", "Object.hasOwn" -> new Shape("boolean", 0, false);
            case "Object.keys" -> new Shape("string", 1, false);
            case "JSON.stringify" -> new Shape("string", 0, false);
            case "JSON.parse" -> unknown();
            case "Math.floor", "Math.ceil", "Math.sqrt", "Math.abs", "Math.min", "Math.max", "Math.round", "Math.pow" -> new Shape("number", 0, false);
            default -> null;
        };
    }

    private String calledFunction(ExpressionNode callee) {
        return callee instanceof IdentifierExpr identifier ? identifier.name() : null;
    }

    private static Shape unknown() { return new Shape("unknown", 0, true); }
    private static String simple(String name) { int dot = name.lastIndexOf('.'); return dot < 0 ? name : name.substring(dot + 1); }
}
