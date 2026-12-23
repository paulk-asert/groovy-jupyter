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
// Tribuo 4.3.2 machine learning, with ONNX models: evaluations show as tables, and provenance (how a model was made) as an outline
//
// Classification, regression, anomaly detection and clustering, reading CSV and JSON, and ONNX models from
// elsewhere, such as scikit-learn. Not Tribuo's XGBoost, TensorFlow and OCI modules, which can be grabbed.
//
// Tribuo asks for ONNX Runtime 1.20, which can't load models that newer tools save. This has 1.28, as
// 1.29 and later send usage events to Microsoft from Linux and macOS, unless ORT_DISABLE_TELEMETRY=1 is set before
// the kernel starts. Tribuo's logging, through java.util.logging, is set to warnings and errors.
def tribuo = ['anomaly-liblinear', 'anomaly-libsvm', 'classification-liblinear', 'classification-libsvm',
              'classification-mnnaivebayes', 'classification-sgd', 'classification-tree', 'clustering-hdbscan', 'clustering-kmeans',
              'common-nearest-neighbour', 'data', 'json', 'onnx', 'regression-liblinear', 'regression-libsvm', 'regression-sgd', 'regression-slm', 'regression-tree']
// grabbed together, so that there's one ONNX Runtime
groovy.grape.Grape.grab([classLoader: this.class.classLoader],
        [group: 'com.microsoft.onnxruntime', module: 'onnxruntime', version: '1.28.0'],
        *tribuo.collect { [group: 'org.tribuo', module: "tribuo-$it".toString(), version: '4.3.2'] })

// %%
import com.oracle.labs.mlrg.olcut.provenance.ListProvenance
import com.oracle.labs.mlrg.olcut.provenance.MapProvenance
import com.oracle.labs.mlrg.olcut.provenance.ObjectProvenance
import com.oracle.labs.mlrg.olcut.provenance.PrimitiveProvenance
import com.oracle.labs.mlrg.olcut.provenance.Provenance
import groovyx.jupyter.GroovyDisplays
import libsvm.svm
import org.dflib.jjava.jupyter.kernel.BaseKernel
import org.tribuo.Model
import org.tribuo.MutableDataset
import org.tribuo.anomaly.AnomalyFactory
import org.tribuo.anomaly.evaluation.AnomalyEvaluation
import org.tribuo.anomaly.evaluation.AnomalyEvaluator
import org.tribuo.classification.Label
import org.tribuo.classification.LabelFactory
import org.tribuo.classification.evaluation.ConfusionMatrix
import org.tribuo.classification.evaluation.LabelEvaluation
import org.tribuo.classification.evaluation.LabelEvaluator
import org.tribuo.clustering.ClusteringFactory
import org.tribuo.data.csv.CSVLoader
import org.tribuo.evaluation.TrainTestSplitter
import org.tribuo.regression.RegressionFactory
import org.tribuo.regression.evaluation.RegressionEvaluation
import org.tribuo.regression.evaluation.RegressionEvaluator

import java.util.logging.Level
import java.util.logging.Logger

/** What the renderers below use. */
class TribuoDisplays {
    private static final Set<String> NAMES = ['class-name', 'className', 'host-short-name']

    static String escape(Object text) {
        text.toString().replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;')
    }

    static String number(double value) {
        String.format(Locale.ROOT, '%.3f', value)
    }

    static String table(List<String> columns, List<List> rows) {
        GroovyDisplays.tableHtml(columns, rows.size()) { row, column -> rows[row][column] }
    }

    /** Values as they are, lists and settings as nested lists: [text, HTML]. */
    static List<String> outline(Provenance provenance, String indent = '') {
        def children
        String heading = ''
        switch (provenance) {
            case PrimitiveProvenance: return [provenance.value.toString(), escape(provenance.value)]
            case ListProvenance: children = provenance.list.collect { ['', it] }; break
            case MapProvenance: children = provenance.map.collect { [it.key, it.value] }; break
            default:
                heading = provenance.className.tokenize('.').last()
                children = provenance.collect { [it.a, it.b] }.findAll { !(it[0] in NAMES) }
        }
        children = children.findAll { name, child -> !(child instanceof ListProvenance && !child.list || child instanceof MapProvenance && !child.map) }
        def text = new StringBuilder(heading), html = new StringBuilder(heading ? "<b>${escape(heading)}</b>" : '')
        if (children) html << '<ul style="margin: 0; text-align: left">'
        for (child in children) {
            def (name, value) = child
            def (childText, childHtml) = outline(value, indent + '  ')
            text << "\n$indent  ${name ? "$name: " : '- '}" << childText
            html << '<li>' << (name ? "${escape(name)}: " : '') << childHtml << '</li>'
        }
        if (children) html << '</ul>'
        [text.toString(), html.toString()]
    }
}

// kept in the session, as java.util.logging forgets a logger's level once nobody has the logger
tribuoLoggers = ['org.tribuo', 'com.oracle.labs.mlrg.olcut'].collect { Logger.getLogger(it).tap { level = Level.WARNING } }

svm.svm_set_print_string_function { } // or it prints its progress

def renderer = BaseKernel.notebookKernel().renderer
def shows = { Class type, Closure<String> html, Closure<String> text = { it.toString() } ->
    renderer.createRegistration(type).preferring('text/html').register { value, context ->
        context.outputContainer.putHTML(html(value))
        context.outputContainer.putText(text(value))
    }
}
def n = TribuoDisplays.&number
def confusion = { ConfusionMatrix matrix ->
    def labels = matrix.labelOrder.findAll { it in matrix.observed() }
    TribuoDisplays.table(['actual \\ predicted'] + labels*.toString(), labels.collect { actual ->
        [actual.toString()] + labels.collect { matrix.confusion(it, actual) as long }
    })
}
shows(ConfusionMatrix, confusion)
shows(LabelEvaluation) { evaluation ->
    def matrix = evaluation.confusionMatrix
    "Accuracy: ${n evaluation.accuracy()}" + TribuoDisplays.table(['class', 'examples', 'precision', 'recall', 'F1'],
            matrix.labelOrder.findAll { it in matrix.observed() }.collect {
                [it.label, matrix.support(it) as long, n(evaluation.precision(it)), n(evaluation.recall(it)), n(evaluation.f1(it))]
            })
}
shows(RegressionEvaluation) { evaluation ->
    TribuoDisplays.table(['predicting', 'R²', 'RMSE', 'mean absolute error'], evaluation.r2().collect { variable, r2 ->
        [variable.names.join(', '), n(r2), n(evaluation.rmse(variable)), n(evaluation.mae(variable))]
    })
}
shows(AnomalyEvaluation) { evaluation ->
    TribuoDisplays.table(['precision', 'recall', 'F1'], [[n(evaluation.precision), n(evaluation.recall), n(evaluation.f1)]])
}
shows(ObjectProvenance, { TribuoDisplays.outline(it)[1] }, { TribuoDisplays.outline(it)[0] })
def summary = { Model model ->
    "${model.getClass().simpleName}, trained on ${model.provenance.datasetProvenance.numExamples} examples with ${model.featureIDMap.size()} features"
            .toString()
}
shows(Model, { TribuoDisplays.escape(summary(it)) + ' (<code>provenance</code> has the rest)' }, summary)

"Tribuo ${Model.package.implementationVersion ?: '4.3.2'}: e.g. import org.tribuo.classification.sgd.linear.LogisticRegressionTrainer"
