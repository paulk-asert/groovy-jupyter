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
// jitLLM in the kernel, as jitllm: language models with nothing else to install, jitllm.stream '...' writes an answer; JDK 22+
//
// The first question downloads a small model, Qwen3 0.6B (640 MB, kept in ~/.cache/jitllm/models, as jitLLM's Spring AI
// starter does). For another, profileSettings 'jitllm', model: 'owner/repository/file.gguf' (from Hugging Face), or a file
// or an https address of a GGUF model. For a GPU, before loading this profile: profileSettings 'jitllm', device: 'metal'.
//
// jitllm.model is jitLLM's own TextGenerationModel, for all that this profile leaves out.

// %% settings
setting 'model', "a GGUF file: a path, an https address, or owner/repository/file.gguf on Hugging Face", live: true,
        initial: 'unsloth/Qwen3-0.6B-GGUF/Qwen3-0.6B-Q8_0.gguf'
setting 'context', 'how many tokens a question, or a whole chat, and its answer can have', live: true, initial: 2048
setting 'device', 'what runs the model: a GPU needs its own driver', choices: ['cpu', 'metal', 'cuda', 'opencl'], initial: 'cpu'
setting 'memory', "the most GPU memory for TornadoVM to use, such as '12GB'", initial: {
    // a Mac's GPU shares the machine's memory; 4GB is TornadoVM's own default
    def machine = java.lang.management.ManagementFactory.operatingSystemMXBean.totalMemorySize >> 30
    System.getProperty('tornado.device.memory') ?: System.getProperty('os.name').startsWith('Mac') ? "${Math.max(4, machine.intdiv(2))}GB".toString() : '4GB'
}

// %%
provides 'jitllm'
if (Runtime.version().feature() < 22) {
    throw new IllegalStateException("the jitllm profile needs JDK 22+, but this kernel runs JDK ${Runtime.version()}: " +
            "point argv[0] in the kernelspec's kernel.json at a newer java")
}
if (ModuleLayer.boot().findModule('jdk.incubator.vector').empty) {
    throw new IllegalStateException('jitLLM needs the jdk.incubator.vector module, which this kernel was started without. ' +
            "Add --add-modules=ALL-SYSTEM to argv in the kernelspec's kernel.json, as the default kernelspec does, and restart the kernel")
}
def device = setting('device')
if (device != 'cpu') {
    def memory = setting('memory').toString()
    // TornadoVM sets itself up once for each JVM
    if ('jitnn-gpu' in profiles().findAll { it.loaded }*.profile) {
        if (tornadoDriver != device) {
            throw new IllegalStateException("the jitnn-gpu profile has set TornadoVM up for $tornadoDriver, so jitllm can't use $device. " +
                    "Restart the kernel to change it, or use device: '$tornadoDriver' or 'cpu'")
        }
        def has = System.getProperty('tornado.device.memory', '4GB')
        if (has != memory) {
            System.err.println "note: the jitnn-gpu profile has set TornadoVM up with $has of GPU memory. For $memory, load jitllm first"
        }
        memory = has
    }
    System.setProperty('tornado.device.memory', memory) // jitLLM reads it too, to plan what will fit
    ['tornado-runtime', "tornado-drivers-$device"].each {
        groovy.grape.Grape.grab(classLoader: this.class.classLoader,
                group: 'io.github.beehive-lab', module: it.toString(), version: '8.3.1-jdk22plus')
    }
    tornadoDriver = device // for the jitnn-gpu profile, if it loads later
}

// %%
// jitLLM declares TornadoVM's API provided, but needs it on the CPU too
@Grab('io.github.beehive-lab:jitllm:3.3.0-jdk22plus')
@Grab('io.github.beehive-lab:tornado-api:8.3.1-jdk22plus')
import org.beehive.jitllm.api.CancellationToken
import org.beehive.jitllm.api.ChatMessage
import org.beehive.jitllm.api.ChatRole
import org.beehive.jitllm.api.DecisionSession
import org.beehive.jitllm.api.FinishReason
import org.beehive.jitllm.api.GenerationRequest
import org.beehive.jitllm.api.GenerationResult
import org.beehive.jitllm.api.GenerationSession
import org.beehive.jitllm.api.LocalModels
import org.beehive.jitllm.api.ModelOptions
import org.beehive.jitllm.api.SessionOptions
import org.beehive.jitllm.api.TextGenerationModel
import org.beehive.jitllm.api.ThinkingMode
import org.beehive.jitllm.runtime.backend.BackendId
import org.beehive.jitllm.runtime.policy.StorageOptions

/** A language model in the kernel: what the jitllm variable is. */
class JitLlm implements groovyx.jupyter.CellListener {
    /** What ask, stream and chat take, beside the text. */
    private static final Map<String, Closure> OPTIONS = [
            maxTokens  : { GenerationRequest.Builder b, v -> b.maxNewTokens(v as int) },
            temperature: { GenerationRequest.Builder b, v -> b.temperature(v as float) },
            topK       : { GenerationRequest.Builder b, v -> b.topK(v as int) },
            topP       : { GenerationRequest.Builder b, v -> b.topP(v as float) },
            seed       : { GenerationRequest.Builder b, v -> b.seed(v as long) }]
    private static final int MAX_TOKENS = 512

    final String device
    // held, as the JVM forgets a logger's level when nothing has it. What's quiet is advice about jitLLM's command line, and tips
    private final java.util.logging.Logger log = java.util.logging.Logger.getLogger('org.beehive.jitllm')
    private String source
    private int context
    private TextGenerationModel loaded
    private GenerationSession session
    private boolean thinking // whether the session's model may
    private final List<ChatMessage> talk = []
    private volatile CancellationToken cancellation
    /** jitLLM's own account of the last answer: its timings() and finishReason(), for instance. */
    GenerationResult last

    JitLlm(String device) {
        this.device = device
        log.level = java.util.logging.Level.SEVERE
    }

    /** The answer to a question, as a String. */
    String ask(Map options = [:], CharSequence question) {
        generate(options, asked(options, question), null)
    }

    /** Writes the answer in the cell's output, a word at a time. */
    void stream(Map options = [:], CharSequence question) {
        generate(options, asked(options, question)) { print it }
        println()
    }

    /** As stream, but with everything said before it in mind, until newChat(). */
    void chat(Map options = [:], CharSequence text) {
        if (options.system) newChat()
        def soFar = talk ?: system(options)
        soFar = soFar + ChatMessage.of(ChatRole.USER, text.toString())
        def answer = generate(options, soFar) { print it }
        println()
        talk.clear()
        talk.addAll(soFar + ChatMessage.of(ChatRole.ASSISTANT, answer))
    }

    /** Forgets what's been said to chat. */
    void newChat() {
        talk.clear()
    }

    /**
     * Which of the labels suits each text best, and how probable the model finds it. It writes nothing: it compares how likely
     * each label's letter is to come first in an answer.
     */
    List<Map<String, Object>> classify(Iterable texts, List labels, String instruction = 'You classify a text.') {
        if (labels.size() < 2 || labels.size() > 26) throw new IllegalArgumentException("give from 2 to 26 labels, not ${labels.size()}")
        def model = getModel()
        closeSession() // the model has room for one
        def rows = []
        quietly {
            DecisionSession.open(model).withCloseable { decide ->
                def tokenizer = decide.model().tokenizer()
                def letters = ('A'..'Z').take(labels.size())
                // the letter's token, with or without a space before it
                def tokens = letters.collectEntries { letter ->
                    [letter, [letter, " $letter".toString()].collect { tokenizer.encodeAsList(it) }
                            .findAll { it && tokenizer.decode([it[0]]).trim() == letter }.collect { it[0] as int }.unique()]
                }
                int[] candidates = tokens.values().flatten() as int[]
                def ask = "$instruction Answer with the letter of the one option that fits it best, nothing else.\n" +
                        [letters, labels].transpose().collect { letter, label -> "$letter: $label" }.join('\n')
                texts.collect { it.toString() }.collate(8).each { batch ->
                    if (Thread.interrupted()) throw new InterruptedException()
                    def asked = batch.collect { [ChatMessage.of(ChatRole.USER, "$ask\n\nText: $it".toString())] }
                    def scores = decide.scoreConversations(asked, batch.collect { candidates } as int[][]).logits()
                    batch.eachWithIndex { text, i ->
                        double most = scores[i].max()
                        def odds = scores[i].collect { Math.exp(it - most) }
                        def each = tokens.values().collect { ids -> odds.indices.findAll { candidates[it] in ids }.sum(0d) { odds[it] } }
                        int best = each.indexOf(each.max())
                        rows << [text: text, label: labels[best], probability: (each[best] / each.sum()).round(2)]
                    }
                }
            }
        }
        rows
    }

    /** jitLLM's own model, which this downloads and loads if need be. Use newSession() after close(). */
    TextGenerationModel getModel() {
        if (loaded == null) {
            def file = JitLlmFiles.find(source)
            def options = ModelOptions.builder().contextLength(context).backend(BackendId.of(device))
            // of OpenCL devices, jitLLM has only NVIDIA's do without this
            if (device == 'opencl' && !deviceName().toUpperCase().contains('NVIDIA')) options.storageOptions(StorageOptions.fp32())
            quietly { loaded = (TextGenerationModel) LocalModels.load(file, options.build()) }
        }
        loaded
    }

    /** Lets go of the model and its memory. The next question loads it again. */
    void close() {
        closeSession()
        loaded?.close()
        loaded = null
    }

    String getSource() { source }

    void setSource(String source) {
        if (source != this.source) {
            close()
            newChat()
            this.source = source
        }
    }

    int getContext() { context }

    void setContext(int context) {
        if (context != this.context) {
            close()
            this.context = context
        }
    }

    void interrupted() {
        cancellation?.cancel()
    }

    String deviceName() {
        if (device == 'cpu') return 'the CPU'
        def runtime = Class.forName('uk.ac.manchester.tornado.api.runtime.TornadoRuntimeProvider', true, getClass().classLoader).tornadoRuntime
        "${runtime.defaultDevice.physicalDevice.deviceName} ($device)"
    }

    String toString() {
        "$source on ${deviceName()}"
    }

    private static List<ChatMessage> system(Map options) {
        options.system ? [ChatMessage.of(ChatRole.SYSTEM, options.system.toString())] : []
    }

    private static List<ChatMessage> asked(Map options, CharSequence question) {
        system(options) + ChatMessage.of(ChatRole.USER, question.toString())
    }

    private String generate(Map options, List<ChatMessage> messages, Closure onText) {
        def unknown = options.keySet() - OPTIONS.keySet() - ['system', 'think']
        if (unknown) throw new IllegalArgumentException("no option ${unknown.join(', ')}. There's ${(OPTIONS.keySet() + ['system', 'think']).join(', ')}")
        open(options.think as boolean)
        def stop = new CancellationToken()
        def request = GenerationRequest.builder().messages(messages).maxNewTokens(MAX_TOKENS).cancellation(stop)
        OPTIONS.each { name, set -> if (options[name] != null) set(request, options[name]) }
        if (onText) request.onToken { onText(it) }
        if (Thread.interrupted()) throw new InterruptedException()
        cancellation = stop
        try {
            quietly { last = session.generate(request.build()) }
        } catch (Throwable t) {
            closeSession() // what it has seen so far is anyone's guess
            throw t
        } finally {
            cancellation = null
        }
        switch (last.finishReason()) {
            case FinishReason.CANCELLED:
                throw new InterruptedException()
            case FinishReason.CONTEXT_FULL:
                def fix = "profileSettings 'jitllm', context: ${context * 2} gives them more room${messages.size() > 2 ? ', and jitllm.newChat() starts again' : ''}"
                if (!last.generatedTokens()) throw new IllegalStateException("there are ${last.promptTokens()} tokens in this, and the model's been given room for $context: $fix")
                System.err.println "\nThe answer was cut short, as it and what came before it can have $context tokens. $fix"
                break
            case FinishReason.MAX_TOKENS:
                if (options.maxTokens == null) System.err.println "\nThe answer was cut short at $MAX_TOKENS tokens. For more, maxTokens: ${MAX_TOKENS * 2}"
        }
        last.text().trim()
    }

    private void open(boolean think) {
        def model = getModel()
        if (session != null && think == thinking) return
        closeSession()
        def options = { ThinkingMode mode -> SessionOptions.builder().thinkingMode(mode).build() }
        try {
            session = model.newSession(options(think ? ThinkingMode.ENABLED : ThinkingMode.DISABLED))
        } catch (IllegalArgumentException | UnsupportedOperationException e) {
            if (think) throw new IllegalArgumentException("$source can't be asked to think", e)
            session = model.newSession(options(ThinkingMode.DEFAULT)) // it doesn't have the choice
        }
        thinking = think
    }

    private void closeSession() {
        session?.close()
        session = null
    }

    /** Without the notes TornadoVM's compiler prints about jitLLM's own code. */
    private void quietly(Closure action) {
        if (device == 'cpu') {
            action()
            return
        }
        def err = System.err
        def filtered = new PrintStream(err, true) {
            void println(String text) {
                if (!text?.startsWith('[TC] ')) super.println(text)
            }
        }
        System.setErr(filtered)
        try {
            action()
        } finally {
            if (System.err.is(filtered)) System.setErr(err)
        }
    }
}

/** Finds a model's file, downloading it the first time. */
class JitLlmFiles {
    static java.nio.file.Path find(String source) {
        def file = new File(source.replaceFirst(/^~(?=\/)/, java.util.regex.Matcher.quoteReplacement(System.getProperty('user.home'))))
        if (file.file) return file.toPath()
        def cache = new File(System.getProperty('user.home'), '.cache/jitllm/models')
        def hub = source =~ /^(?:hf:\/\/)?([\w.-]+)\/([\w.-]+)\/([\w.\/-]+\.gguf)$/
        if (hub && !source.contains('..')) {
            def (owner, repository, name) = hub[0].tail()
            def kept = new File(cache, "$owner/$repository/$name")
            if (kept.file) return kept.toPath()
            // where Hugging Face's own tools keep them
            def shared = new File(System.getenv('HF_HUB_CACHE') ?: "${System.getenv('HF_HOME') ?: System.getProperty('user.home') + '/.cache/huggingface'}/hub",
                    "models--$owner--$repository/snapshots")
            def there = shared.listFiles()?.collect { new File(it, name) }?.find { it.file }
            return (there ?: download("https://huggingface.co/$owner/$repository/resolve/main/$name", kept)).toPath()
        }
        if (source.startsWith('https://')) {
            def uri = new URI(source)
            def kept = new File(cache, "$uri.host/${uri.path.tokenize('/').findAll { it != '..' }.join('/')}")
            return (kept.file ? kept : download(source, kept)).toPath()
        }
        throw new FileNotFoundException("there's no model file $source. Give a path, an https address, or owner/repository/file.gguf for one on Hugging Face")
    }

    private static File download(String address, File target) {
        // a step at a time, as Hugging Face gives the file's checksum with the first redirect
        def at = new URI(address)
        String checksum = null
        HttpURLConnection connection = null
        for (int hops = 0; ; hops++) {
            connection = (HttpURLConnection) at.toURL().openConnection()
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            int status = connection.responseCode
            checksum = checksum ?: connection.getHeaderField('X-Linked-Etag')?.replace('"', '')
            if (status == 200) break
            def next = status in [301, 302, 303, 307, 308] ? connection.getHeaderField('Location') : null
            connection.disconnect()
            if (next == null || hops == 10) {
                throw new IOException("downloading $address gave HTTP $status" + (status in [401, 403] ? ". There may be no such model, or it may need " +
                        "you to accept its terms on Hugging Face first. If so, download it there, and give its path" : status == 404 ? ': is that its name?' : ''))
            }
            at = at.resolve(next)
            if (at.scheme != 'https') throw new IOException("$address leads to $at, which isn't https")
        }
        long size = connection.contentLengthLong
        target.parentFile.mkdirs()
        def partial = File.createTempFile(target.name, '.part', target.parentFile)
        try {
            def digest = java.security.MessageDigest.getInstance('SHA-256')
            connection.inputStream.withCloseable { input ->
                partial.withOutputStream { output ->
                    def megabytes = Math.max(1, Math.ceilDiv(size, 1_000_000L)) as int
                    groovyx.jupyter.Notebook.progress(megabytes, "${target.name}, MB") {
                        if (Thread.interrupted()) throw new InterruptedException()
                        byte[] bytes = size < 0 ? input.readAllBytes() : input.readNBytes(1_000_000)
                        digest.update(bytes)
                        output.write(bytes)
                    }
                }
            }
            if (size >= 0 && partial.length() != size) throw new IOException("the download of $address stopped early. Try again")
            if (checksum ==~ /[0-9a-f]{64}/ && digest.digest().encodeHex().toString() != checksum) {
                throw new IOException("what came from $address isn't what its checksum says it should be. Try again")
            }
            java.nio.file.Files.move(partial.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            target
        } finally {
            partial.delete()
        }
    }
}

// %%
def llm = new JitLlm(setting('device'))
setting 'model', get: { llm.source }, set: { llm.source = it as String }
setting 'context', get: { llm.context }, set: { llm.context = it as int }
groovyx.jupyter.GroovyEvaluator.current().addCellListener(llm)
jitllm = llm

"jitLLM 3.3.0 as jitllm, on ${llm.deviceName()}: jitllm.stream '...' writes an answer"
