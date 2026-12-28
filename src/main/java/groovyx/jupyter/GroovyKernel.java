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

import groovy.lang.GroovySystem;
import groovy.lang.MetaClass;
import groovy.lang.MetaMethod;
import groovy.lang.MetaProperty;
import groovy.lang.Script;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.codehaus.groovy.runtime.StackTraceUtils;
import org.codehaus.groovy.runtime.powerassert.PowerAssertionError;
import org.dflib.jjava.jupyter.channels.JupyterConnection;
import org.dflib.jjava.jupyter.channels.ShellReplyEnvironment;
import org.dflib.jjava.jupyter.messages.Header;
import org.dflib.jjava.jupyter.messages.Message;
import org.dflib.jjava.jupyter.messages.publish.PublishError;
import org.dflib.jjava.jupyter.messages.reply.CompleteReply;
import org.dflib.jjava.jupyter.messages.reply.ErrorReply;
import org.dflib.jjava.jupyter.messages.reply.HistoryReply;
import org.dflib.jjava.jupyter.messages.reply.InspectReply;
import org.dflib.jjava.jupyter.messages.request.CompleteRequest;
import org.dflib.jjava.jupyter.messages.request.ExecuteRequest;
import org.dflib.jjava.jupyter.messages.request.HistoryRequest;
import org.dflib.jjava.jupyter.messages.request.InspectRequest;
import org.dflib.jjava.jupyter.kernel.BaseKernel;
import org.dflib.jjava.jupyter.kernel.BaseKernelBuilder;
import org.dflib.jjava.jupyter.kernel.HelpLink;
import org.dflib.jjava.jupyter.kernel.JupyterIO;
import org.dflib.jjava.jupyter.kernel.LanguageInfo;
import org.dflib.jjava.jupyter.kernel.ReplacementOptions;
import org.dflib.jjava.jupyter.kernel.comm.CommManager;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.Renderer;
import org.dflib.jjava.jupyter.kernel.history.HistoryManager;
import org.dflib.jjava.jupyter.kernel.magic.MagicTranspiler;
import org.dflib.jjava.jupyter.kernel.magic.MagicsRegistry;
import org.dflib.jjava.jupyter.kernel.magic.MagicsResolver;
import org.dflib.jjava.jupyter.kernel.util.StringStyler;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Jupyter kernel for the Apache Groovy programming language.
 * <p>
 * Executes cells ({@link GroovyEvaluator}), displays results via the renderer,
 * answers is_complete from syntax, and answers completion and inspection from
 * Groovy's language server together with the live binding ({@link LanguageSupport}).
 */
public class GroovyKernel extends BaseKernel {

    static final String KERNEL_NAME = "groovy-jupyter";
    static final String KERNEL_VERSION = readVersion();

    /** The version the build recorded (version.txt), or "unknown" if run without it. */
    private static String readVersion() {
        try (InputStream in = GroovyKernel.class.getResourceAsStream("version.txt")) {
            return in == null ? "unknown" : new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "unknown";
        }
    }

    private static final Set<String> KEYWORDS = Set.of(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
            "continue", "def", "default", "do", "double", "else", "enum", "extends", "false", "final",
            "finally", "float", "for", "if", "implements", "import", "in", "instanceof", "int", "interface",
            "long", "native", "new", "null", "package", "private", "protected", "public", "record", "return",
            "short", "static", "super", "switch", "synchronized", "this", "throw", "throws", "trait",
            "transient", "true", "try", "var", "void", "volatile", "while");

    // "<binding variable>.<member prefix>" immediately before the cursor
    private static final Pattern MEMBER_ACCESS =
            Pattern.compile("([A-Za-z_$][A-Za-z0-9_$]*)\\.([A-Za-z0-9_$]*)$");

    private static final int MAX_TRACE_LINES = 20;
    private static final int EXCERPT_CONTEXT = 2; // lines shown either side of the one that failed
    private static final int MAX_EXCERPT_WIDTH = 160;

    private final GroovyEvaluator evaluator;
    private final LanguageSupport language; // null when this Groovy has no language server (before Groovy 7)
    private final GrabProgress grabProgress;
    private int knownLoaderUrlCount = -1;
    private KernelConnection connection;
    private volatile CapturedOutput capturing; // when set, takes what's displayed

    protected GroovyKernel(
            String name,
            String version,
            LanguageInfo languageInfo,
            List<HelpLink> helpLinks,
            HistoryManager historyManager,
            JupyterIO io,
            CommManager commManager,
            Renderer renderer,
            MagicsResolver magicsResolver,
            MagicsRegistry magicsRegistry,
            boolean extensionsEnabled,
            StringStyler errorStyler,
            GroovyEvaluator evaluator) {
        super(name, version, languageInfo, helpLinks, historyManager, io, commManager, renderer,
                magicsResolver, magicsRegistry, extensionsEnabled, errorStyler);
        this.evaluator = evaluator;
        this.language = hasLanguageServer() ? new LanguageSupport(evaluator) : null;
        GroovyDisplays.registerAll(renderer);
        if (renderer instanceof SvgFallbackRenderer own) {
            own.setSession(evaluator.getClassLoader(), new OutputTransforms(evaluator.getBinding(),
                    extensionsEnabled ? evaluator::libraryTransforms : List::of), new JvmRepr(evaluator::loadedClass));
        }
        this.grabProgress = new GrabProgress((first, data) -> {
            if (first) {
                io.display.display(data);
            } else {
                io.display.updateDisplay(data);
            }
        });
    }

    @Override
    public void onStartup() {
        super.onStartup();
        grabProgress.install();
    }

    @Override
    public void becomeHandlerForConnection(JupyterConnection connection) {
        super.becomeHandlerForConnection(connection);
        connection.setHandler(DebugMessages.REQUEST, new DebugMessages(evaluator, getRenderer()).publishing(connection.getIOPub()::sendMessage)::handle);
        this.connection = connection instanceof KernelConnection own ? own : null;
    }

    /**
     * Adds what jjava-jupyter leaves out of running a cell: a failed cell aborts those
     * queued behind it ({@code stop_on_error}), silent requests show nothing, and only
     * requests stored in the history use up an execution count.
     */
    @Override
    protected synchronized void handleExecuteRequest(ShellReplyEnvironment env, Message<ExecuteRequest> message) {
        ExecuteRequest request = message.getContent();
        ExecuteEnvironment watched = new ExecuteEnvironment(env, request.isSilent(), executionCount.get());
        super.handleExecuteRequest(watched, message);
        watched.finish();
        if (request.isSilent() || !request.shouldStoreHistory()) {
            executionCount.decrementAndGet();
        }
        if (watched.failed() && request.shouldStopOnError() && connection != null) {
            // taken before the failure is reported, so that no request sent in response to it is among them
            List<Message<?>> queued = connection.takeQueued();
            env.resolveDeferrals();
            connection.abort(queued);
        }
    }

    /** The kernel keeps no history, and says so, where jjava-jupyter leaves the frontend waiting for a reply. */
    @Override
    protected void handleHistoryRequest(ShellReplyEnvironment env, Message<HistoryRequest> message) {
        if (getHistoryManager() != null) {
            super.handleHistoryRequest(env, message);
            return;
        }
        env.setBusyDeferIdle();
        env.reply(new HistoryReply(List.of()));
    }

    // Jupyter counts a cursor position in characters (code points), and Java in chars, two for an emoji

    @Override
    protected void handleCompleteRequest(ShellReplyEnvironment env, Message<CompleteRequest> message) {
        String code = message.getContent().getCode();
        int cursor = message.getContent().getCursorPos();
        env.setBusyDeferIdle();
        try {
            ReplacementOptions options = complete(code, charIndex(code, cursor));
            env.reply(options == null ? new CompleteReply(List.of(), cursor, cursor, Map.of())
                    : new CompleteReply(options.getReplacements(), code.codePointCount(0, options.getSourceStart()),
                            code.codePointCount(0, options.getSourceEnd()), Map.of()));
        } catch (Throwable e) {
            env.replyError(CompleteReply.MESSAGE_TYPE.error(), CellError.reply(e));
        }
    }

    @Override
    protected void handleInspectRequest(ShellReplyEnvironment env, Message<InspectRequest> message) {
        InspectRequest request = message.getContent();
        env.setBusyDeferIdle();
        try {
            DisplayData found = inspect(request.getCode(), charIndex(request.getCode(), request.getCursorPos()),
                    request.getDetailLevel() > 0);
            env.reply(new InspectReply(found != null, DisplayData.emptyIfNull(found)));
        } catch (Throwable e) {
            env.replyError(InspectReply.MESSAGE_TYPE.error(), CellError.reply(e));
        }
    }

    static int charIndex(String code, int codePoints) {
        return code.offsetByCodePoints(0, Math.max(0, Math.min(codePoints, code.codePointCount(0, code.length()))));
    }

    @Override
    public void display(DisplayData data) {
        if (capturing != null) {
            capturing.add(data);
        } else {
            super.display(data);
        }
    }

    /**
     * Runs {@code body}, returning what it prints, displays and returns (or the error it
     * fails with) as notebook outputs, rather than showing it. For profiles, e.g. {@code widgets}.
     */
    public List<Map<String, Object>> capture(Callable<?> body) {
        CapturedOutput outer = capturing;
        capturing = new CapturedOutput(this);
        try {
            return capturing.of(body);
        } finally {
            capturing = outer;
        }
    }

    /** Whether what's displayed now is being captured, rather than shown. */
    public boolean isCapturing() {
        return capturing != null;
    }

    /**
     * Whether groovy-lsp, Groovy's language server, came with the kernel: it does
     * from Groovy 7. Without it completion knows the binding, keywords and a
     * variable's members, and there are no tooltips.
     */
    static boolean hasLanguageServer() {
        try {
            // LanguageSupport links against the server, so it's not to be touched without it
            Class.forName("org.apache.groovy.lsp.GroovyLanguageClient", false, GroovyKernel.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public GroovyEvaluator getEvaluator() {
        return evaluator;
    }

    @Override
    public String getBanner() {
        return String.format("Groovy %s · JDK %s (%s) · %s %s · Jupyter protocol v%s",
                GroovySystem.getVersion(),
                System.getProperty("java.version"),
                System.getProperty("java.vendor"),
                name, version,
                Header.PROTOCOL_VERISON);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> T unchecked(Throwable e) throws T {
        throw (T) e;
    }

    @Override
    protected Object doEval(String source) {
        Object result;
        try {
            result = evaluator.eval(source);
        } catch (Error e) {
            // The base execute handler catches only Exception; an escaping Error
            // (AssertionError from a failed power assert, OutOfMemoryError, ...)
            // would kill the shell-channel loop and hang the kernel. Wrap it so the
            // normal error path applies; formatError unwraps for display.
            throw new CellError(e);
        } catch (Exception e) {
            if (evaluator.wasInterrupted() && !(e instanceof InterruptedException)) {
                // however the library it was in put it
                throw GroovyKernel.<RuntimeException>unchecked(new InterruptedException().initCause(e));
            }
            throw e;
        } finally {
            grabProgress.finish();
        }
        // A grab may have grown the session classpath: newly reachable Extension
        // services (renderer SPI jars) get installed, idempotently.
        rescanExtensionsIfClasspathGrew();
        // Normalize Groovy CharSequence flavors (GString et al.): the base Text renderer
        // registers for CharSequence and puts the raw object into the mime bundle, which
        // Gson would serialize structurally (GStringImpl internals) instead of as text.
        if (result instanceof CharSequence && !(result instanceof String)) {
            return result.toString();
        }
        return result;
    }

    private void rescanExtensionsIfClasspathGrew() {
        if (!extensionsEnabled) {
            return;
        }
        int urlCount = evaluator.getClassLoader().getURLs().length;
        if (urlCount != knownLoaderUrlCount) {
            knownLoaderUrlCount = urlCount;
            installExtensions(evaluator.getClassLoader());
        }
    }

    /**
     * Carries a JVM Error out of cell execution as an Exception the base kernel can handle.
     * jjava-jupyter reports an exception by its class, so the message starts with the name of
     * the error itself, for {@link #named} to report instead.
     */
    public static class CellError extends RuntimeException {
        private static final String SEPARATOR = ": ";

        public CellError(Error cause) {
            super(cause.getClass().getSimpleName() + SEPARATOR + Objects.toString(cause.getMessage(), ""), cause);
        }

        static ErrorReply reply(Throwable e) {
            return named(ErrorReply.of(e instanceof Error error ? new CellError(error) : (Exception) e));
        }

        static ErrorReply named(ErrorReply error) {
            if (!isCellError(error.getErrorName())) {
                return error;
            }
            String[] parts = error.getErrorMessage().split(SEPARATOR, 2);
            return new ErrorReply(parts[0], parts[1], error.getStacktrace());
        }

        static PublishError named(PublishError error) {
            if (!isCellError(error.getErrorName())) {
                return error;
            }
            String[] parts = error.getErrorMessage().split(SEPARATOR, 2);
            return new PublishError(parts[0], parts[1], error.getStacktrace());
        }

        private static boolean isCellError(String name) {
            return CellError.class.getSimpleName().equals(name);
        }
    }

    @Override
    public DisplayData inspect(String code, int at, boolean extraDetail) {
        String markdown = language == null ? null : language.hover(code, at);
        if (markdown == null) {
            return null;
        }
        // plain text too, for frontends that don't render Markdown
        DisplayData data = new DisplayData(LanguageSupport.plain(markdown));
        data.putMarkdown(markdown);
        return data;
    }

    @Override
    public void onShutdown(boolean isRestarting) {
        if (language != null) {
            language.close();
        }
        super.onShutdown(isRestarting);
    }

    @Override
    public void interrupt() {
        evaluator.interruptEval();
    }

    @Override
    protected List<String> formatError(Throwable e) {
        if (e instanceof InterruptedException) {
            List<String> lines = new ArrayList<>(List.of(errorStyler.secondary("Execution interrupted.")));
            Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            Throwable first = null;
            for (Throwable cause = e.getCause(); cause != null && seen.add(cause); cause = cause.getCause()) {
                if (cause instanceof InterruptedException) {
                    return lines;
                }
                first = cause;
            }
            if (first != null) { // most likely only how a library says so, but it could be something else
                lines.add(errorStyler.secondary("It ended with: " + first));
            }
            return lines;
        }
        if (e instanceof CellError && e.getCause() != null) {
            e = e.getCause();
        }
        Throwable sanitized = StackTraceUtils.sanitize(e);
        List<String> lines = new ArrayList<>(
                // multi-line messages (power asserts!) render as the primary block
                errorStyler.primaryLines(sanitized.getClass().getSimpleName()
                        + (sanitized.getMessage() != null ? ": " + sanitized.getMessage() : "")));
        addTrace(lines, sanitized);
        addCauses(lines, sanitized);
        return lines;
    }

    /**
     * What caused the error, and what caused that, down to where it began, which is often the only one that says what's wrong:
     * libraries that run a cell's code elsewhere wrap its errors several times. If it began in a cell, shows where.
     */
    private void addCauses(List<String> lines, Throwable error) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(error);
        Throwable first = error;
        for (Throwable cause = error.getCause(); cause != null && seen.add(cause); cause = cause.getCause()) {
            first = StackTraceUtils.sanitize(cause); // not deepSanitize, which never returns if an error is among its own causes
            Throwable next = cause.getCause();
            // a wrapper given no message of its own has its cause's
            if (next == null || !next.toString().equals(cause.getMessage())) {
                lines.add(errorStyler.secondary("Caused by: " + cause));
            }
        }
        if (first == error) {
            return;
        }
        for (StackTraceElement frame : first.getStackTrace()) {
            String source = evaluator.cellSource(frame.getFileName());
            if (source != null) {
                if (!List.of(error.getStackTrace()).contains(frame)) { // else it's shown above
                    lines.add(errorStyler.secondary("at " + frame));
                    if (source.strip().lines().count() > 1) {
                        addExcerpt(lines, source, frame.getLineNumber());
                    }
                }
                return;
            }
        }
    }

    /**
     * The stack trace, less the kernel's own frames, with a cell's code around the line that failed:
     * once for each cell, so for a method from an earlier cell, both where it failed and where it was called.
     */
    private void addTrace(List<String> lines, Throwable error) {
        StackTraceElement[] trace = error.getStackTrace();
        int outermost = -1; // the last frame in a cell: what's after it is how the kernel ran the cell
        for (int i = 0; i < trace.length; i++) {
            if (evaluator.cellSource(trace[i].getFileName()) != null) {
                outermost = i;
            }
        }
        Set<String> shownCells = new HashSet<>();
        int shown = 0;
        boolean skipping = false;
        for (int i = 0; i < (outermost < 0 ? trace.length : outermost + 1); i++) {
            StackTraceElement frame = trace[i];
            String cls = frame.getClassName();
            if (cls.startsWith("groovyx.jupyter.") || cls.startsWith("org.dflib.jjava.")) {
                if (outermost < 0) {
                    break;
                }
                continue; // kernel plumbing is noise to a notebook user
            }
            String source = evaluator.cellSource(frame.getFileName());
            boolean newCell = source != null && shownCells.add(frame.getFileName());
            if (shown >= MAX_TRACE_LINES && !newCell) { // however deep the trace, say where in the cell it was
                skipping = true;
                continue;
            }
            if (skipping) {
                lines.add(errorStyler.secondary("..."));
                skipping = false;
            }
            lines.add(errorStyler.secondary("at " + frame));
            shown++;
            // a power assertion shows its own code, and a cell of one line is just above
            if (newCell && !(error instanceof PowerAssertionError && shownCells.size() == 1)
                    && !(i == outermost && source.strip().lines().count() == 1)) {
                addExcerpt(lines, source, frame.getLineNumber());
            }
        }
        if (skipping) {
            lines.add(errorStyler.secondary("..."));
        }
    }

    /** The line with an arrow, and those around it. */
    private void addExcerpt(List<String> lines, String source, int failed) {
        List<String> code = source.lines().toList();
        if (failed < 1 || failed > code.size()) {
            return;
        }
        int last = Math.min(code.size(), failed + EXCERPT_CONTEXT);
        int width = String.valueOf(last).length();
        for (int number = Math.max(1, failed - EXCERPT_CONTEXT); number <= last; number++) {
            String text = code.get(number - 1);
            if (text.length() > MAX_EXCERPT_WIDTH) {
                text = text.substring(0, MAX_EXCERPT_WIDTH) + "…";
            }
            String line = (number == failed ? "--> " : "    ") + String.format("%" + width + "d", number) + "  " + text;
            lines.add(number == failed ? errorStyler.primary(line) : line);
        }
    }

    /**
     * Completes the identifier ending at {@code at}, with the language server's
     * help where there is one ({@link #hasLanguageServer()}). After a dot, the members
     * of the receiver's static type, from Groovy's language server (so chains
     * and the cell's own variables work), together with those of its runtime
     * metaclass when the receiver is a binding variable. Otherwise binding
     * variables, keywords, the classes the session imported or defined, what
     * the cell declares, and what the language server finds in scope.
     */
    @Override
    public ReplacementOptions complete(String code, int at) {
        int start = at;
        while (start > 0 && Character.isJavaIdentifierPart(code.charAt(start - 1))) {
            start--;
        }
        String prefix = code.substring(start, at);
        boolean member = start > 0 && code.charAt(start - 1) == '.';
        if (start == at && !member) {
            return null; // nothing typed
        }
        Set<String> matches = new TreeSet<>(language == null ? List.of() : language.complete(code, at));
        if (member) {
            addRuntimeMembers(matches, code.substring(0, at));
        } else {
            for (Object variable : evaluator.getBinding().getVariables().keySet()) {
                addMatch(matches, String.valueOf(variable), prefix);
            }
            for (String keyword : KEYWORDS) {
                addMatch(matches, keyword, prefix);
            }
            // the classes the session can name: those it imported, and those earlier cells defined
            for (Map<String, Object> row : evaluator.importsTable()) {
                String name = String.valueOf(row.get("name"));
                if (Character.isJavaIdentifierStart(name.charAt(0)) && name.indexOf(' ') < 0) {
                    addMatch(matches, name, prefix);
                }
            }
            for (Class<?> defined : evaluator.getClassLoader().getLoadedClasses()) {
                if (!Script.class.isAssignableFrom(defined) && defined.getName().indexOf('.') < 0) {
                    addMatch(matches, defined.getName(), prefix);
                }
            }
        }
        return matches.isEmpty() ? null : new ReplacementOptions(new ArrayList<>(matches), start, at);
    }

    /**
     * For {@code bindingVar.<prefix>}: the runtime metaclass's methods and
     * properties (including Groovy extension methods), which know of members the
     * static type doesn't have: those of the value's actual class, and methods
     * added to its metaclass.
     */
    private void addRuntimeMembers(Set<String> matches, String upToCursor) {
        Matcher m = MEMBER_ACCESS.matcher(upToCursor);
        if (!m.find()) {
            return;
        }
        String varName = m.group(1);
        String prefix = m.group(2);
        if (!evaluator.getBinding().hasVariable(varName)) {
            return;
        }
        Object value = evaluator.getBinding().getVariable(varName);
        if (value == null) {
            return;
        }
        MetaClass metaClass = InvokerHelper.getMetaClass(value);
        for (MetaMethod method : metaClass.getMethods()) {
            addMatch(matches, method.getName(), prefix);
        }
        for (MetaMethod method : metaClass.getMetaMethods()) {
            addMatch(matches, method.getName(), prefix);
        }
        for (MetaProperty property : metaClass.getProperties()) {
            addMatch(matches, property.getName(), prefix);
        }
    }

    private static void addMatch(Set<String> matches, String name, String prefix) {
        if (name.startsWith(prefix) && !name.contains("$")) {
            matches.add(name);
        }
    }

    @Override
    public String isComplete(String code) {
        switch (evaluator.checkSyntax(code)) {
            case COMPLETE:
                return IS_COMPLETE_YES;
            case INCOMPLETE:
                return ""; // incomplete, continue on next line with no indent
            case INVALID:
            default:
                return IS_COMPLETE_BAD;
        }
    }

    @Override
    protected ClassLoader getClassLoader() {
        // extensions (renderer SPI jars arriving via @Grab) load against the session classloader
        return evaluator.getClassLoader();
    }

    public static class Builder extends BaseKernelBuilder<Builder, GroovyKernel> {

        private Builder() {
        }

        @Override
        public GroovyKernel build() {
            LanguageInfo languageInfo = new LanguageInfo.Builder("groovy")
                    .version(GroovySystem.getVersion())
                    .mimetype("text/x-groovy")
                    .fileExtension(".groovy")
                    .pygments("groovy")
                    .codemirror("groovy")
                    .build();
            GroovyEvaluator evaluator = new GroovyEvaluator();

            return new GroovyKernel(
                    name != null ? name : KERNEL_NAME,
                    version != null ? version : KERNEL_VERSION,
                    languageInfo,
                    buildHelpLinks(),
                    buildHistoryManager(),
                    buildJupyterIO(buildJupyterIOEncoding()),
                    new SessionComms(evaluator),
                    buildRenderer(),
                    buildNoOpMagicsResolver(),
                    buildMagicsRegistry(),
                    buildExtensionsEnabled(),
                    buildErrorStyler(),
                    evaluator);
        }

        @Override
        protected Renderer buildRenderer() {
            return new SvgFallbackRenderer();
        }

        protected List<HelpLink> buildHelpLinks() {
            return List.of(
                    new HelpLink("Apache Groovy documentation", "https://groovy-lang.org/documentation.html"),
                    new HelpLink("groovy-jupyter", "https://github.com/paulk-asert/groovy-jupyter"));
        }

        /**
         * Phase 0 has no magics ({@code @Grab} covers dependencies), so cell source
         * passes through untouched — a bare {@code %} in Groovy code must never be
         * misparsed as a magic.
         */
        protected MagicsResolver buildNoOpMagicsResolver() {
            return new MagicsResolver("\u0000%", "\u0000%%", new MagicTranspiler()) {
                @Override
                public String resolve(String cellSource) {
                    return cellSource;
                }
            };
        }
    }
}
