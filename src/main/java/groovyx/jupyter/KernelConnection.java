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

import org.dflib.jjava.jupyter.channels.JupyterConnection;
import org.dflib.jjava.jupyter.channels.ShellHandler;
import org.dflib.jjava.jupyter.channels.ShellReplyEnvironment;
import org.dflib.jjava.jupyter.kernel.KernelConnectionProperties;
import org.dflib.jjava.jupyter.messages.Message;
import org.dflib.jjava.jupyter.messages.MessageType;
import org.dflib.jjava.jupyter.messages.reply.ExecuteReply;
import org.zeromq.ZMQ;

import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A connection that can abort the cells queued behind one that failed, as
 * {@code stop_on_error} asks: a frontend's "Run All" sends every cell at once.
 * It also publishes all of a cell's output, however much there is.
 * To be dropped once jjava-jupyter does this itself.
 */
class KernelConnection extends JupyterConnection {

    KernelConnection(KernelConnectionProperties properties) throws NoSuchAlgorithmException, InvalidKeyException {
        super(properties);
        // ZeroMQ discards what's published while 1000 messages wait to go out, by default. One of
        // them could be the idle status, without which a cell looks as if it's still running.
        iopub.setSndHWM(0);
    }

    /** Takes the requests already waiting on the shell channel. Only for the shell channel's own thread. */
    List<Message<?>> takeQueued() {
        List<Message<?>> queued = new ArrayList<>();
        while ((shell.getEvents() & ZMQ.Poller.POLLIN) != 0) {
            queued.add(shell.readMessage());
        }
        return queued;
    }

    /** Answers each request taken: those to run a cell with "aborted", any other as usual. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    void abort(List<Message<?>> queued) {
        for (Message<?> message : queued) {
            MessageType<?> type = message.getHeader().getType();
            ShellReplyEnvironment env = prepareReplyEnv(shell, message);
            try {
                if (type == MessageType.EXECUTE_REQUEST) {
                    env.setBusyDeferIdle();
                    env.reply(new Message(message, ExecuteReply.MESSAGE_TYPE, Map.of("status", "aborted")));
                } else {
                    ShellHandler handler = getHandler(type);
                    if (handler != null) {
                        handler.handle(env, message);
                    }
                }
            } finally {
                env.resolveDeferrals();
            }
            if (env.isMarkedForShutdown()) {
                close();
                return;
            }
        }
    }
}
