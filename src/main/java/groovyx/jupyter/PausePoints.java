/*
 *  Licensed to the Apache Software Foundation (ASF) under one
 *  or more contributor license agreements.  See the NOTICE file
 *  distributed with this work for additional information
 *  regarding copyright ownership.  The ASF licenses this file
 *  to you under the Apache License, Version 2.0 (the
 *  "License"); you may not use this file except in compliance
 *  with the License.  You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *  KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 */
package groovyx.jupyter;

import org.codehaus.groovy.ast.ClassCodeVisitorSupport;
import org.codehaus.groovy.ast.ClassHelper;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.MethodNode;
import org.codehaus.groovy.ast.Parameter;
import org.codehaus.groovy.ast.Variable;
import org.codehaus.groovy.ast.VariableScope;
import org.codehaus.groovy.ast.expr.ArgumentListExpression;
import org.codehaus.groovy.ast.expr.BooleanExpression;
import org.codehaus.groovy.ast.expr.ClosureExpression;
import org.codehaus.groovy.ast.expr.ConstantExpression;
import org.codehaus.groovy.ast.expr.ConstructorCallExpression;
import org.codehaus.groovy.ast.expr.DeclarationExpression;
import org.codehaus.groovy.ast.expr.EmptyExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.expr.MapExpression;
import org.codehaus.groovy.ast.expr.StaticMethodCallExpression;
import org.codehaus.groovy.ast.expr.VariableExpression;
import org.codehaus.groovy.ast.stmt.BlockStatement;
import org.codehaus.groovy.ast.stmt.BreakStatement;
import org.codehaus.groovy.ast.stmt.CaseStatement;
import org.codehaus.groovy.ast.stmt.CatchStatement;
import org.codehaus.groovy.ast.stmt.DoWhileStatement;
import org.codehaus.groovy.ast.stmt.EmptyStatement;
import org.codehaus.groovy.ast.stmt.ExpressionStatement;
import org.codehaus.groovy.ast.stmt.ForStatement;
import org.codehaus.groovy.ast.stmt.IfStatement;
import org.codehaus.groovy.ast.stmt.Statement;
import org.codehaus.groovy.ast.stmt.SwitchStatement;
import org.codehaus.groovy.ast.stmt.ThrowStatement;
import org.codehaus.groovy.ast.stmt.TryCatchStatement;
import org.codehaus.groovy.ast.stmt.WhileStatement;
import org.codehaus.groovy.classgen.GeneratorContext;
import org.codehaus.groovy.classgen.VariableScopeVisitor;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.control.customizers.CompilationCustomizer;
import org.codehaus.groovy.syntax.Token;
import org.codehaus.groovy.syntax.Types;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Puts a {@link PausePoint} ahead of each statement of the cells the {@link Debugger} covers, which is none while it's off:
 * <pre>
 * if (PausePoint.wanted('Cell3.groovy', 7, true)) PausePoint.reached('Cell3.groovy', 7, true, [n: n, total: total])
 * </pre>
 * And around the whole of each method and closure, so that an error's variables can be told from those of other calls:
 * <pre>
 * def $call1 = PausePoint.entering('Cell3.groovy', 5, 9)
 * try { ... } catch (Throwable $error) { throw PausePoint.failing($call1, $error) } finally { PausePoint.left($call1) }
 * </pre>
 * That comes after the transforms that take a cell's code to mean something else, such as Spock's, and before static compilation.
 * <p>
 * A closure lists its own variables, and those from outside that it uses anyway. If it had to hold on to the rest too,
 * it might no longer be something that Spark, say, can send elsewhere to run.
 */
final class PausePoints extends CompilationCustomizer {

    private static final ClassNode PAUSE_POINT = ClassHelper.make(PausePoint.class);

    private final Predicate<String> covered;

    PausePoints(Predicate<String> covered) {
        super(CompilePhase.CANONICALIZATION);
        this.covered = covered;
    }

    @Override
    public void call(SourceUnit source, GeneratorContext context, ClassNode type) {
        if (covered.test(source.getName())) {
            new Inserter(source).visitClass(type);
            new VariableScopeVisitor(source).visitClass(type);
        }
    }

    /** The lines of a parsed source that have a statement to pause at. This leaves the source with pause points, not to be compiled. */
    static NavigableSet<Integer> lines(SourceUnit parsed) {
        NavigableSet<Integer> lines = new TreeSet<>();
        for (ClassNode type : parsed.getAST().getClasses()) {
            Inserter inserter = new Inserter(parsed);
            inserter.visitClass(type);
            lines.addAll(inserter.lines);
        }
        return lines;
    }

    private static final class Inserter extends ClassCodeVisitorSupport {

        private final SourceUnit source;
        private final Set<Integer> lines = new HashSet<>(); // with a statement so far
        private Deque<List<String>> scopes = new ArrayDeque<>(); // the names in each block, the innermost first
        private boolean showsThis;
        private Statement caseEnd;
        private int calls;

        Inserter(SourceUnit source) {
            this.source = source;
            scopes.push(new ArrayList<>());
        }

        @Override
        protected SourceUnit getSourceUnit() {
            return source;
        }

        private void inScope(List<String> names, Runnable body) {
            scopes.push(new ArrayList<>(names));
            try {
                body.run();
            } finally {
                scopes.pop();
            }
        }

        private static List<String> names(Parameter... parameters) {
            List<String> names = new ArrayList<>();
            if (parameters != null) {
                for (Parameter parameter : parameters) {
                    if (parameter != null && parameter != ForStatement.FOR_LOOP_DUMMY) {
                        names.add(parameter.getName());
                    }
                }
            }
            return names;
        }

        @Override
        protected void visitConstructorOrMethod(MethodNode method, boolean isConstructor) {
            if (method.isSynthetic()) {
                return;
            }
            showsThis = !method.isStatic() && !method.getDeclaringClass().isScript();
            inScope(names(method.getParameters()), () -> super.visitConstructorOrMethod(method, isConstructor));
            method.setCode(noted(method.getCode()));
            showsThis = false;
        }

        @Override
        public void visitClosureExpression(ClosureExpression closure) {
            Deque<List<String>> outside = scopes;
            boolean outsideShowsThis = showsThis;
            scopes = new ArrayDeque<>();
            scopes.push(new ArrayList<>());
            showsThis = false;
            VariableScope scope = closure.getVariableScope();
            if (scope != null) {
                for (Iterator<Variable> used = scope.getReferencedLocalVariablesIterator(); used.hasNext(); ) {
                    scopes.peek().add(used.next().getName());
                }
            }
            Parameter[] parameters = closure.getParameters();
            closure.setCode(block(closure.getCode()));
            inScope(parameters != null && parameters.length == 0 ? List.of("it") : names(parameters),
                    () -> super.visitClosureExpression(closure));
            closure.setCode(noted(closure.getCode()));
            scopes = outside;
            showsThis = outsideShowsThis;
        }

        @Override
        public void visitDeclarationExpression(DeclarationExpression declaration) {
            super.visitDeclarationExpression(declaration);
            List<String> names = scopes.peek();
            if (declaration.isMultipleAssignmentDeclaration()) {
                for (Expression declared : declaration.getTupleExpression().getExpressions()) {
                    if (declared instanceof VariableExpression variable) {
                        names.add(variable.getName());
                    }
                }
            } else {
                VariableExpression variable = declaration.getVariableExpression();
                // a final one can't be looked at until it has a value, which may be on another line
                if (!variable.isFinal() || !(declaration.getRightExpression() instanceof EmptyExpression)) {
                    names.add(variable.getName());
                }
            }
        }

        @Override
        public void visitBlockStatement(BlockStatement block) {
            inScope(List.of(), () -> {
                List<Statement> statements = new ArrayList<>();
                for (Statement statement : List.copyOf(block.getStatements())) {
                    if (statement.getLineNumber() > 0 && !(statement instanceof BlockStatement) && !isSpecialCall(statement) && statement != caseEnd) {
                        statements.add(pausePoint(statement));
                    }
                    statement.visit(this);
                    statements.add(statement);
                }
                block.getStatements().clear();
                block.getStatements().addAll(statements);
            });
        }

        /** Nothing can come before a constructor's {@code this(...)} or {@code super(...)}. */
        private static boolean isSpecialCall(Statement statement) {
            return statement instanceof ExpressionStatement expression
                    && expression.getExpression() instanceof ConstructorCallExpression call && call.isSpecialCall();
        }

        /** A method or closure's code, with its beginning and end noted. */
        private Statement noted(Statement code) {
            if (!(code instanceof BlockStatement block)) {
                return code;
            }
            int from = Integer.MAX_VALUE, to = 0;
            for (Statement statement : block.getStatements()) {
                if (statement.getLineNumber() > 0) {
                    from = Math.min(from, statement.getLineNumber());
                    to = Math.max(to, statement.getLastLineNumber());
                }
            }
            if (to == 0) {
                return code; // it's not from the cell
            }
            List<Statement> statements = new ArrayList<>();
            List<Statement> rest = new ArrayList<>(block.getStatements());
            if (isSpecialCall(rest.get(0))) {
                statements.add(rest.remove(0));
            }
            VariableExpression call = new VariableExpression("$call" + ++calls); // each its own, as they can be inside one another
            ArgumentListExpression where = new ArgumentListExpression(new ConstantExpression(source.getName()),
                    new ConstantExpression(from, true), new ConstantExpression(to, true));
            statements.add(new ExpressionStatement(new DeclarationExpression(call, Token.newSymbol(Types.ASSIGN, -1, -1),
                    new StaticMethodCallExpression(PAUSE_POINT, "entering", where))));
            TryCatchStatement whole = new TryCatchStatement(new BlockStatement(rest, new VariableScope()), new ExpressionStatement(
                    new StaticMethodCallExpression(PAUSE_POINT, "left", new ArgumentListExpression(new VariableExpression(call.getName())))));
            Parameter error = new Parameter(ClassHelper.THROWABLE_TYPE.getPlainNodeReference(), "$error" + calls);
            whole.addCatch(new CatchStatement(error, new BlockStatement(new ArrayList<>(List.of(new ThrowStatement(
                    new StaticMethodCallExpression(PAUSE_POINT, "failing", new ArgumentListExpression(
                            new VariableExpression(call.getName()), new VariableExpression(error.getName())))))), new VariableScope())));
            statements.add(whole);
            BlockStatement noted = new BlockStatement(statements, new VariableScope());
            noted.setSourcePosition(block);
            return noted;
        }

        private Statement pausePoint(Statement statement) {
            int line = statement.getLineNumber();
            boolean first = lines.add(line);
            Set<String> names = new LinkedHashSet<>();
            if (showsThis) {
                names.add("this");
            }
            for (Iterator<List<String>> each = scopes.descendingIterator(); each.hasNext(); ) {
                names.addAll(each.next());
            }
            MapExpression locals = new MapExpression();
            for (String name : names) {
                if (!name.equals("_") && !name.startsWith("__") && name.indexOf('$') < 0) { // not to be seen, or not a name at all
                    locals.addMapEntryExpression(new ConstantExpression(name), new VariableExpression(name));
                }
            }
            Statement reached = new ExpressionStatement(call(statement, "reached", first, locals));
            reached.setSourcePosition(statement);
            Statement point = new IfStatement(new BooleanExpression(call(statement, "wanted", first, null)), reached, EmptyStatement.INSTANCE);
            point.setSourcePosition(statement);
            return point;
        }

        private Expression call(Statement at, String method, boolean first, MapExpression locals) {
            ArgumentListExpression arguments = new ArgumentListExpression();
            arguments.addExpression(new ConstantExpression(source.getName()));
            arguments.addExpression(new ConstantExpression(at.getLineNumber(), true));
            arguments.addExpression(new ConstantExpression(first, true));
            if (locals != null) {
                arguments.addExpression(locals);
            }
            Expression call = new StaticMethodCallExpression(PAUSE_POINT, method, arguments);
            call.setSourcePosition(at);
            return call;
        }

        /** Somewhere to put a pause point, for a statement that's not in braces. */
        private static Statement block(Statement statement) {
            if (statement == null || statement instanceof BlockStatement || statement instanceof EmptyStatement) {
                return statement;
            }
            BlockStatement block = new BlockStatement(new ArrayList<>(List.of(statement)), new VariableScope());
            block.setSourcePosition(statement);
            return block;
        }

        @Override
        public void visitForLoop(ForStatement loop) {
            loop.setLoopBlock(block(loop.getLoopBlock()));
            inScope(names(loop.getIndexVariable(), loop.getValueVariable()), () -> super.visitForLoop(loop));
        }

        @Override
        public void visitWhileLoop(WhileStatement loop) {
            loop.setLoopBlock(block(loop.getLoopBlock()));
            super.visitWhileLoop(loop);
        }

        @Override
        public void visitDoWhileLoop(DoWhileStatement loop) {
            loop.setLoopBlock(block(loop.getLoopBlock()));
            super.visitDoWhileLoop(loop);
        }

        @Override
        public void visitIfElse(IfStatement statement) {
            statement.setIfBlock(block(statement.getIfBlock()));
            statement.setElseBlock(block(statement.getElseBlock()));
            super.visitIfElse(statement);
        }

        @Override
        public void visitSwitch(SwitchStatement statement) {
            statement.setDefaultStatement(block(statement.getDefaultStatement()));
            super.visitSwitch(statement);
        }

        @Override
        public void visitCaseStatement(CaseStatement statement) {
            statement.setCode(block(statement.getCode()));
            if (statement.getCode() instanceof BlockStatement block && !block.isEmpty()
                    && block.getStatements().get(block.getStatements().size() - 1) instanceof BreakStatement end) {
                caseEnd = end; // what's just before it may be the value to return, which Groovy tells by their being together
            }
            super.visitCaseStatement(statement);
        }

        @Override
        public void visitCatchStatement(CatchStatement statement) {
            inScope(names(statement.getVariable()), () -> super.visitCatchStatement(statement));
        }
    }
}
