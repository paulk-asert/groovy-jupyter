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

import java.util.ArrayList;
import java.util.List;

import org.codehaus.groovy.ast.ClassHelper;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.expr.BinaryExpression;
import org.codehaus.groovy.ast.expr.ConstantExpression;
import org.codehaus.groovy.ast.expr.DeclarationExpression;
import org.codehaus.groovy.ast.expr.EmptyExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.expr.TupleExpression;
import org.codehaus.groovy.ast.expr.VariableExpression;
import org.codehaus.groovy.ast.stmt.ExpressionStatement;
import org.codehaus.groovy.ast.stmt.Statement;
import org.codehaus.groovy.classgen.GeneratorContext;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.control.customizers.CompilationCustomizer;
import org.codehaus.groovy.syntax.Token;
import org.codehaus.groovy.syntax.Types;

/**
 * Lifts top-level variable declarations in a cell ({@code def x = 1},
 * {@code int x = 1}, {@code def (a, b) = [1, 2]}) so the values land in the
 * shared session {@link groovy.lang.Binding} and persist across cells — the
 * classic notebook expectation, which plain Groovy script semantics do not
 * provide (script locals evaporate when the cell ends).
 * <p>
 * Rules:
 * <ul>
 *   <li>only statements at the top level of the cell body are lifted — locals
 *       inside blocks, loops, closures, methods and classes keep normal scoping;</li>
 *   <li>{@code def x = ...} becomes the assignment {@code x = ...};</li>
 *   <li>typed declarations and tuple declarations are kept, under hidden
 *       names, and followed by assignments copying each value into the
 *       binding: {@code int x = "7"} becomes {@code int __lifted_x = "7"; x = __lifted_x}.
 *       Groovy itself still does the typed coercion and the destructuring
 *       (including rest {@code *t} and map {@code (name: n)} forms); the static
 *       type is not tracked afterwards, as binding variables are dynamic;</li>
 *   <li>{@code _} placeholders in tuple declarations are not lifted;</li>
 *   <li>annotated declarations (e.g. {@code @Field}) are left untouched;</li>
 *   <li>declarations without an initializer get the type's default value.</li>
 * </ul>
 * A lifted declaration that ends a cell still gives the declaration's value.
 */
public class DeclarationLifting extends CompilationCustomizer {

    private static final String HIDDEN_PREFIX = "__lifted_";

    public DeclarationLifting() {
        super(CompilePhase.CONVERSION);
    }

    @Override
    public void call(SourceUnit source, GeneratorContext context, ClassNode classNode) {
        if (!classNode.isScript() || classNode.getName().startsWith(Profiles.SCRIPT_PREFIX)) {
            return; // profile cells keep plain script semantics: def stays local
        }
        // the statement list is shared with the script class's run() body,
        // so changing it in place transforms the generated script
        List<Statement> statements = source.getAST().getStatementBlock().getStatements();
        for (int i = 0; i < statements.size(); i++) {
            if (!(statements.get(i) instanceof ExpressionStatement)) {
                continue;
            }
            ExpressionStatement exprStatement = (ExpressionStatement) statements.get(i);
            if (!(exprStatement.getExpression() instanceof DeclarationExpression)) {
                continue;
            }
            DeclarationExpression decl = (DeclarationExpression) exprStatement.getExpression();
            if (!decl.getAnnotations().isEmpty()) {
                continue;
            }
            boolean last = i == statements.size() - 1;
            List<Statement> added = decl.isMultipleAssignmentDeclaration()
                    ? liftTuple(exprStatement, decl, i, last)
                    : liftSingle(exprStatement, decl, i);
            statements.addAll(i + 1, added);
            i += added.size();
        }
    }

    private static List<Statement> liftSingle(ExpressionStatement exprStatement, DeclarationExpression decl, int index) {
        VariableExpression declared = decl.getVariableExpression();
        Expression init = decl.getRightExpression();
        if (init == null || init instanceof EmptyExpression) {
            exprStatement.setExpression(assign(declared.getName(), defaultValueFor(declared.getOriginType()), decl));
            return List.of();
        }
        if (declared.isDynamicTyped()) {
            exprStatement.setExpression(assign(declared.getName(), init, decl));
            return List.of();
        }
        // keep the typed declaration so Groovy coerces exactly as it would for a local
        VariableExpression hidden = hide(declared, index);
        DeclarationExpression hiddenDecl = new DeclarationExpression(hidden, decl.getOperation(), init);
        hiddenDecl.setSourcePosition(decl);
        exprStatement.setExpression(hiddenDecl);
        return List.of(new ExpressionStatement(assign(declared.getName(), new VariableExpression(hidden.getName()), decl)));
    }

    private static List<Statement> liftTuple(ExpressionStatement exprStatement, DeclarationExpression decl, int index, boolean last) {
        List<Expression> targets = decl.getTupleExpression().getExpressions();
        if (!targets.stream().allMatch(VariableExpression.class::isInstance)) {
            return List.of(); // an unexpected shape: leave it cell-local
        }
        List<Statement> added = new ArrayList<>();
        Expression rhs = decl.getRightExpression();
        if (last) {
            // a cell ending in `def (a, b) = rhs` shows rhs, so evaluate it once into a hidden local
            VariableExpression value = new VariableExpression(HIDDEN_PREFIX + index + "_value");
            DeclarationExpression valueDecl = new DeclarationExpression(value, decl.getOperation(), rhs);
            valueDecl.setSourcePosition(decl);
            exprStatement.setExpression(valueDecl);
            rhs = new VariableExpression(value.getName());
        }
        List<Expression> hiddenTargets = new ArrayList<>();
        List<Statement> copies = new ArrayList<>();
        for (Expression target : targets) {
            VariableExpression declared = (VariableExpression) target;
            if ("_".equals(declared.getName())) {
                hiddenTargets.add(declared);
                continue;
            }
            VariableExpression hidden = hide(declared, index);
            hiddenTargets.add(hidden);
            copies.add(new ExpressionStatement(assign(declared.getName(), new VariableExpression(hidden.getName()), decl)));
        }
        DeclarationExpression hiddenDecl = new DeclarationExpression(new TupleExpression(hiddenTargets), decl.getOperation(), rhs);
        hiddenDecl.setSourcePosition(decl);
        if (last) {
            added.add(new ExpressionStatement(hiddenDecl));
        } else {
            exprStatement.setExpression(hiddenDecl);
        }
        added.addAll(copies);
        if (last) {
            added.add(new ExpressionStatement(rhs));
        }
        return added;
    }

    /** A copy of a declared variable under a name cell code can't clash with, keeping its type, modifiers and metadata (e.g. rest or map-key markers). */
    private static VariableExpression hide(VariableExpression declared, int index) {
        VariableExpression hidden = new VariableExpression(
                HIDDEN_PREFIX + index + "_" + declared.getName(), declared.getOriginType());
        hidden.setModifiers(declared.getModifiers());
        hidden.copyNodeMetaData(declared);
        hidden.setSourcePosition(declared);
        return hidden;
    }

    private static BinaryExpression assign(String name, Expression value, Expression position) {
        VariableExpression target = new VariableExpression(name);
        target.setSourcePosition(position);
        BinaryExpression assignment = new BinaryExpression(
                target,
                Token.newSymbol(Types.ASSIGN, position.getLineNumber(), position.getColumnNumber()),
                value);
        assignment.setSourcePosition(position);
        return assignment;
    }

    private static Expression defaultValueFor(ClassNode type) {
        if (ClassHelper.isPrimitiveBoolean(type)) {
            return ConstantExpression.PRIM_FALSE;
        }
        if (ClassHelper.isPrimitiveChar(type)) {
            return new ConstantExpression('\0');
        }
        if (ClassHelper.isPrimitiveType(type)) {
            return new ConstantExpression(0);
        }
        return ConstantExpression.NULL;
    }
}
