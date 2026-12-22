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
import org.dflib.jjava.jupyter.messages.publish.PublishExecuteInput;
import org.dflib.jjava.jupyter.messages.publish.PublishExecuteResult;
import org.dflib.jjava.jupyter.messages.reply.ErrorReply;

/**
 * Passes one execute request's replies on, noting whether it failed, and leaving out
 * the input and result of a silent one (code a frontend runs for itself).
 */
class ExecuteEnvironment extends ShellReplyEnvironment {

    private final ShellReplyEnvironment target;
    private final boolean silent;
    private boolean failed;

    ExecuteEnvironment(ShellReplyEnvironment target, boolean silent) {
        super(null, null, null, null);
        this.target = target;
        this.silent = silent;
    }

    boolean failed() {
        return failed;
    }

    @Override
    public MessageContext getContext() {
        return target.getContext();
    }

    @Override
    public void publish(Message<?> message) {
        target.publish(message);
    }

    @Override
    public <T extends ContentType<T>> void publish(T content) {
        if (!silent || !(content instanceof PublishExecuteInput || content instanceof PublishExecuteResult)) {
            target.publish(content);
        }
    }

    @Override
    public void reply(Message<?> message) {
        target.reply(message);
    }

    @Override
    public <T extends ContentType<T>> void reply(T content) {
        target.reply(content);
    }

    @Override
    public void replyError(MessageType<?> type, ErrorReply error) {
        failed = true;
        target.replyError(type, error);
    }

    @Override
    public ShellReplyEnvironment defer() {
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
        return target.readFromStdIn(prompt, isPassword);
    }
}
