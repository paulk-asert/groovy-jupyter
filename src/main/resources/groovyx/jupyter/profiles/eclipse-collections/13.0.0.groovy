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
// Eclipse Collections 13.0.0: Lists, Bags, Multimaps, IntLists and so on imported, with bags, multimaps, partitions and primitive maps shown as tables
//
// Its lists, sets and maps are Java's too, so the kernel shows them as it does those. Where Groovy has a method of the
// same name that takes a closure (groupBy, countBy, collect), Groovy's is the one called, and returns Java's collections.
// For Eclipse Collections' own, and so a multimap or a bag, say so: fruit.groupBy({ it.colour } as Function)
@Grab('org.eclipse.collections:eclipse-collections:13.0.0')
import org.eclipse.collections.api.bag.Bag
import org.eclipse.collections.api.block.function.Function
import org.eclipse.collections.api.factory.primitive.*
import org.eclipse.collections.impl.factory.*
import org.eclipse.collections.impl.list.Interval
import org.eclipse.collections.impl.list.primitive.IntInterval
import org.eclipse.collections.impl.list.primitive.LongInterval
import org.eclipse.collections.impl.tuple.Tuples
import org.eclipse.collections.impl.tuple.primitive.PrimitiveTuples

// %%
import groovyx.jupyter.GroovyDisplays
import org.dflib.jjava.jupyter.kernel.BaseKernel
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType
import org.eclipse.collections.api.PrimitiveIterable
import org.eclipse.collections.api.bag.sorted.SortedBag
import org.eclipse.collections.api.map.primitive.PrimitiveObjectMap
import org.eclipse.collections.api.multimap.Multimap
import org.eclipse.collections.api.partition.PartitionIterable

def renderer = BaseKernel.notebookKernel().renderer
def primitives = ['Boolean', 'Byte', 'Char', 'Double', 'Float', 'Int', 'Long', 'Short']
def loader = this.class.classLoader
// a table with a row for each of Eclipse Collections' pairs
def pairs = { List<String> columns, Iterable rows, context ->
    def all = rows.toList()
    context.outputContainer.putHTML(GroovyDisplays.tableHtml(columns, all.size()) { row, column -> column ? all[row].two : all[row].one })
}

// the most frequent first, except that a sorted bag stays in its own order. As text, a bag would repeat each item
def bag = { value, context ->
    pairs(['item', 'count'], value.topOccurrences(value.sizeDistinct()), context)
    context.outputContainer.putText(value.toStringOfItemToCount())
}
renderer.createRegistration(Bag).preferring('text/html').register(bag)
// (by its entries, as the map is also an Iterable of its values, and Groovy may pick its collect for those)
renderer.createRegistration(SortedBag).preferring('text/html').register { value, context ->
    pairs(['item', 'count'], value.toMapOfItemToCount().entrySet().collect { Tuples.pair(it.key, it.value) }, context)
    context.outputContainer.putText(value.toStringOfItemToCount())
}

renderer.createRegistration(Multimap).preferring('text/html').register { value, context ->
    pairs(['key', 'values'], value.keyMultiValuePairsView(), context)
}

// a partition's toString() doesn't say what's in it
renderer.createRegistration(PartitionIterable).preferring('text/html').register { value, context ->
    pairs(['partition', 'values'], [Tuples.pair('selected', value.selected), Tuples.pair('rejected', value.rejected)], context)
    context.outputContainer.putText("selected: $value.selected\nrejected: $value.rejected".toString())
}

def map = { value, context -> pairs(['key', 'value'], value.keyValuesView(), context) }
renderer.createRegistration(PrimitiveObjectMap).preferring('text/html').register(map)

// The primitive ones all come here, as which of their interfaces is found first varies. Maps and bags are as above. The rest,
// such as an IntList, show as an array would: not all of a long one, and with displaySettings' decimals
renderer.createRegistration(PrimitiveIterable).preferring('text/html').register { value, context ->
    if (value instanceof CharSequence) {
        return // Strings.asChars('...') and the like are text already
    }
    if (value.respondsTo('keyValuesView')) {
        return map(value, context)
    }
    if (value.respondsTo('topOccurrences')) {
        return bag(value, context)
    }
    def kind = primitives.find { loader.loadClass("org.eclipse.collections.api.${it}Iterable").isInstance(value) }
    def values = value."${kind.toLowerCase()}Iterator"()
    def shown = []
    while (shown.size() < 100 && values.hasNext()) {
        shown << values.next()
    }
    def text = context.renderer.render(shown as Object[]).getData(MIMEType.TEXT_PLAIN)
    context.outputContainer.putText(values.hasNext() ? "${text[0..-2]}, … (${value.size()} in all)]".toString() : text)
}

"Eclipse Collections 13.0.0: e.g. Bags.mutable.with('a', 'b', 'a')"
