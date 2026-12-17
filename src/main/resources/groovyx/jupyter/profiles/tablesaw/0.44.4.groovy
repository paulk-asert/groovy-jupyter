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
// Tablesaw 0.44.4 data frames; tech.tablesaw.api.* imported, and tables and columns shown as HTML tables
//
// The aggregate functions (mean, median, count, ...) aren't imported: with them imported, count = 3
// is an error, as count is then a constant. Import those you need:
//   import static tech.tablesaw.aggregate.AggregateFunctions.median
// Tablesaw logs through SLF4J: profile 'slf4j-fallback' brings a quiet backend if the session has none.
profile 'slf4j-fallback:1.0.0'

// %%
@Grab('tech.tablesaw:tablesaw-core:0.44.4')
import tech.tablesaw.api.*

// %%
import groovyx.jupyter.GroovyDisplays
import org.dflib.jjava.jupyter.kernel.BaseKernel
import tech.tablesaw.columns.Column

// getString, unlike get, uses the column's formatter and leaves missing values blank
def renderer = BaseKernel.notebookKernel().renderer
renderer.createRegistration(Table).preferring('text/html').register { table, context ->
    context.outputContainer.putHTML(GroovyDisplays.tableHtml(table.columnNames(), table.rowCount()) { row, column ->
        table.getString(row, column)
    })
}
renderer.createRegistration(Column).preferring('text/html').register { column, context ->
    context.outputContainer.putHTML(GroovyDisplays.tableHtml([column.name()], column.size()) { row, _ -> column.getString(row) })
}

'Tablesaw 0.44.4: Table and the column classes imported, e.g. Table.read().csv(path)'
