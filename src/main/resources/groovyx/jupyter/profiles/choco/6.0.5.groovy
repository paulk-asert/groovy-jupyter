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
// Choco 6.0.5 constraint solving: solutions, variables, models and statistics shown as tables, and + - * % ** between variables
//
// The operators build Choco's expressions, as add, sub, mul, mod and pow do: (a + b * 2).eq(c).post(). Comparisons keep their
// names (eq, ne, lt, le, gt, ge), as Groovy's == and < give true or false. / already works, as Groovy calls div for it.
//
// Choco brings a logging backend that discards everything, which would silence other libraries too, so it's left out.
profile 'slf4j-fallback:1.0.0'

// %%
@Grab('org.choco-solver:choco-solver:6.0.5')
@GrabExclude('org.slf4j:slf4j-nop')
import org.chocosolver.solver.*
import org.chocosolver.solver.constraints.*
import org.chocosolver.solver.search.strategy.Search
import org.chocosolver.solver.variables.*

// %%
import groovyx.jupyter.GroovyDisplays
import org.chocosolver.solver.expression.discrete.arithmetic.ArExpression
import org.chocosolver.solver.search.measure.IMeasures
import org.codehaus.groovy.reflection.ClassInfo
import org.codehaus.groovy.reflection.ReflectionCache
import org.codehaus.groovy.runtime.metaclass.NewInstanceMetaMethod
import org.dflib.jjava.jupyter.kernel.BaseKernel

class ChocoOperators {
    static ArExpression plus(ArExpression a, ArExpression b) { a.add(b) }
    static ArExpression plus(ArExpression a, Integer b) { a.add(b) }
    static ArExpression plus(Integer a, ArExpression b) { b.add(a) }
    static ArExpression minus(ArExpression a, ArExpression b) { a.sub(b) }
    static ArExpression minus(ArExpression a, Integer b) { a.sub(b) }
    static ArExpression minus(Integer a, ArExpression b) { b.neg().add(a) }
    static ArExpression multiply(ArExpression a, ArExpression b) { a.mul(b) }
    static ArExpression multiply(ArExpression a, Integer b) { a.mul(b) }
    static ArExpression multiply(Integer a, ArExpression b) { b.mul(a) }
    static ArExpression remainder(ArExpression a, ArExpression b) { a.mod(b) }
    static ArExpression remainder(ArExpression a, Integer b) { a.mod(b) }
    static ArExpression power(ArExpression a, Integer b) { a.pow(b) }
    static ArExpression negative(ArExpression a) { a.neg() }
}

/** What the renderers below use. */
class ChocoDisplays {
    /** Whether Choco made the variable for its own use, as it does to work out an expression: IV_7, sum_exp_2 and so on. */
    static boolean helper(Variable v) {
        (v.typeAndKind & Variable.TYPE) != Variable.VAR || v.name ==~ /(TMP|BV|IV|RV|SV|REIF|\w+_exp)_\d+/
    }

    /** Without the helpers, unless that leaves nothing, as when a model's own variables weren't given names. */
    static List<Variable> own(Variable[] all) {
        all.findAll { !helper(it) } ?: all.toList()
    }

    /** A variable's name, with b - 1 for what Choco calls 1.(b) + -1. */
    static String name(Variable v) {
        v.name.replaceFirst(/^1\.\((.+)\) \+ (-?)(\d+)$/) { all, of, minus, by -> "$of ${minus ?: '+'} $by" }
    }

    /** What a variable can still be: 3, or {1..9}. */
    static String values(Variable v) {
        def text = v.toString()
        def prefix = "$v.name = ".toString()
        text.startsWith(prefix) ? text.substring(prefix.size()) : text
    }

    static Map<String, Object> row(Solution solution) {
        if (solution.@empty) return [:]
        own(solution.@varsToStore).findAll { !(it instanceof GraphVar) }.collectEntries { v ->
            switch (v) {
                case IntVar: return [v.name, solution.getIntVal(v)]
                case SetVar: return [v.name, solution.getSetVal(v).toList()]
                case RealVar:
                    def (low, high) = solution.getRealBounds(v)
                    return [v.name, low == high ? low : "$low to $high"]
            }
            [v.name, '']
        }
    }

    static String table(Map<String, ?> values, List<String> columns) {
        def rows = values.entrySet().toList()
        GroovyDisplays.tableHtml(columns, rows.size()) { row, column -> column ? rows[row].value : rows[row].key }
    }

    /** The rule itself if that's short, such as [X =/= 0], or else the variables it's about. */
    static String about(Constraint constraint) {
        def parts = constraint.propagators
        if (parts.size() == 1 && parts[0].toString().size() <= 80) return parts[0].toString()
        def names = parts.collectMany { it.vars.toList() }.collect { name(it) }.unique()
        names.size() > 12 ? "${names.take(10).join(', ')}, … (${names.size()} in all)" : names.join(', ')
    }

    static String model(Model model) {
        def shown = own(model.vars)
        def hidden = model.nbVars - shown.size()
        def goal = model.objective ? "${model.resolutionPolicy.name().toLowerCase()} ${model.objective.name}" : 'find a solution'
        def summary = "$model.name: $goal, with ${model.nbVars} variables and ${model.nbCstrs} constraints".toString()
        "<p>${groovy.xml.XmlUtil.escapeXml(summary)}</p>" +
                GroovyDisplays.tableHtml(['variable', 'values'], shown.size()) { row, column -> column ? values(shown[row]) : shown[row].name } +
                (hidden ? "<p><em>… and $hidden that Choco made for its own use</em></p>" : '') +
                GroovyDisplays.tableHtml(['constraint', 'about'], model.nbCstrs) { row, column -> column ? about(model.cstrs[row]) : model.cstrs[row].name }
    }

    static Map<String, Object> statistics(IMeasures m) {
        [search: m.searchState.name().toLowerCase(), solutions: m.solutionCount] +
                (m.hasObjective() && m.solutionCount ? ['best so far': m.boundsManager.bestSolutionValue] : [:]) +
                [nodes: m.nodeCount, 'dead ends': m.failCount, backtracks: m.backTrackCount, seconds: m.timeCount.round(3)]
    }
}

// as Groovy does for a library's extension methods, telling classes it has already met
ReflectionCache.getCachedClass(ChocoOperators).methods.findAll { it.static && it.public && !it.synthetic }
        .collect { new NewInstanceMetaMethod(it) }.groupBy { it.declaringClass }.each { type, methods ->
    def types = [type] as Set
    ClassInfo.onAllClassInfo { info ->
        if (type.theClass.isAssignableFrom(info.theClass)) types << info.cachedClass
    }
    types*.addNewMopMethods(methods)
}

GroovyDisplays.showAsRows(Solution) { ChocoDisplays.row(it) }
GroovyDisplays.showAsRows(Variable) { [variable: it.name, values: ChocoDisplays.values(it)] }

def renderer = BaseKernel.notebookKernel().renderer
def shows = { Class type, Closure<String> html, Closure<String> text = { it.toString() } ->
    renderer.createRegistration(type).preferring('text/html').register { value, context ->
        context.outputContainer.putHTML(html(value))
        context.outputContainer.putText(text(value))
    }
}
shows(Solution) { ChocoDisplays.table(ChocoDisplays.row(it), ['variable', 'value']) }
shows(Model, { ChocoDisplays.model(it) }) { it.toString().trim() }
[Solver, IMeasures].each { type ->
    shows(type, { ChocoDisplays.table(ChocoDisplays.statistics(it), ['statistic', 'value']) }) { it.toOneLineString() }
}
// a grid of variables, such as a sudoku's, as a grid of what they can be
[IntVar[][], BoolVar[][]].each { type ->
    renderer.createRegistration(type).preferring('text/html').register { value, context ->
        context.outputContainer.assign(context.renderer.render(value.collect { row -> row.collect { ChocoDisplays.values(it) } as String[] } as String[][]))
    }
}

'Choco 6.0.5: Model, Solver, the variable classes and Search imported'
