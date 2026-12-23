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

import org.dflib.jjava.jupyter.channels.ShellReplyEnvironment;
import org.dflib.jjava.jupyter.messages.ContentType;
import org.dflib.jjava.jupyter.messages.Message;
import org.dflib.jjava.jupyter.messages.MessageContext;
import org.dflib.jjava.jupyter.messages.MessageType;
import org.dflib.jjava.jupyter.messages.publish.PublishError;
import org.dflib.jjava.jupyter.messages.publish.PublishExecuteInput;
import org.dflib.jjava.jupyter.messages.publish.PublishExecuteResult;
import org.dflib.jjava.jupyter.messages.publish.PublishStream;
import org.dflib.jjava.jupyter.messages.reply.ErrorReply;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Passes one execute request's replies on, noting whether it failed, and leaving out
 * the input and result of a silent one (code a frontend runs for itself).
 * <p>
 * Each line printed arrives here by itself. The first is passed on at once, and those that
 * follow within {@link #BATCH_MILLIS} go together, as a message for each would swamp the
 * frontend. Whatever else the cell sends goes after what it had printed by then.
 */
class ExecuteEnvironment extends ShellReplyEnvironment {

    static final int BATCH_MILLIS = 50;
    private static final int BATCH_CHARS = 1 << 16;
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "cell-output");
        thread.setDaemon(true);
        return thread;
    });

    private final StringBuilder printed = new StringBuilder();
    private PublishStream.StreamType printedTo;
    private long lastSent = System.nanoTime() - TimeUnit.MILLISECONDS.toNanos(BATCH_MILLIS);
    private boolean flushDue;
    private boolean deferring; // the target holds back the next message it's given, so that mustn't be printed text
    private boolean finished;
    private final ShellReplyEnvironment target;
    private final boolean silent;
    private final int count;
    private boolean failed;

    ExecuteEnvironment(ShellReplyEnvironment target, boolean silent, int count) {
        super(null, null, null, null);
        this.target = target;
        this.silent = silent;
        this.count = count;
    }

    boolean failed() {
        return failed;
    }

    @Override
    public MessageContext getContext() {
        return target.getContext();
    }

    private synchronized void print(PublishStream text) {
        if (printedTo != text.getStreamType()) {
            flush();
            printedTo = text.getStreamType();
        }
        printed.append(text.getText());
        long wait = BATCH_MILLIS - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastSent);
        if (finished || wait <= 0 || printed.length() >= BATCH_CHARS) {
            flush();
        } else if (!flushDue) {
            flushDue = true;
            TIMER.schedule(this::flushOnTime, wait, TimeUnit.MILLISECONDS);
        }
    }

    private synchronized void flushOnTime() {
        flushDue = false;
        flush();
    }

    private synchronized void flush() {
        if (!printed.isEmpty() && !deferring) {
            String text = printed.toString();
            printed.setLength(0);
            target.publish(new PublishStream(printedTo, text));
            lastSent = System.nanoTime();
        }
    }

    /** Sends what's still to be sent. Anything printed later, by a thread the cell left running, isn't held back. */
    synchronized void finish() {
        finished = true;
        flush();
    }

    @Override
    public synchronized void publish(Message<?> message) {
        flush();
        target.publish(message);
        deferring = false;
    }

    @Override
    public synchronized <T extends ContentType<T>> void publish(T content) {
        if (content instanceof PublishStream text) {
            print(text);
        } else if (content instanceof PublishError error) {
            flush();
            target.publish(GroovyKernel.CellError.named(error));
            deferring = false;
        } else if (!silent || !(content instanceof PublishExecuteInput || content instanceof PublishExecuteResult)) {
            flush();
            target.publish(content);
            deferring = false;
        }
    }

    @Override
    public synchronized void reply(Message<?> message) {
        target.reply(message);
        deferring = false;
    }

    @Override
    public synchronized <T extends ContentType<T>> void reply(T content) {
        target.reply(content);
        deferring = false;
    }

    @Override
    public synchronized void replyError(MessageType<?> type, ErrorReply error) {
        failed = true;
        ErrorReply named = GroovyKernel.CellError.named(error);
        named.setExecutionCount(count);
        target.replyError(type, named);
        deferring = false;
    }

    @Override
    public synchronized ShellReplyEnvironment defer() {
        flush();
        deferring = true;
        target.defer();
        return this;
    }

    @Override
    public void defer(Runnable action) {
        target.defer(action);
    }

    @Override
    public void resolveDeferrals() {
        target.resolveDeferrals();
    }

    @Override
    public String readFromStdIn(String prompt, boolean isPassword) {
        flush();
        return target.readFromStdIn(prompt, isPassword);
    }
}
