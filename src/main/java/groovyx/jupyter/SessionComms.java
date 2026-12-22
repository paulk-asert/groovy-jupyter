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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.ToNumberPolicy;
import org.dflib.jjava.jupyter.channels.ReplyEnvironment;
import org.dflib.jjava.jupyter.kernel.comm.Comm;
import org.dflib.jjava.jupyter.kernel.comm.CommManager;
import org.dflib.jjava.jupyter.messages.Message;
import org.dflib.jjava.jupyter.messages.MessageContext;
import org.dflib.jjava.jupyter.messages.comm.CommCloseCommand;
import org.dflib.jjava.jupyter.messages.comm.CommMsgCommand;
import org.dflib.jjava.jupyter.messages.comm.CommOpenCommand;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Comms (Jupyter's two-way channels to the frontend) for cells and profiles. They
 * take and give plain Maps, as the JSON classes jjava's own use are the kernel's,
 * hidden from the session. The {@code widgets} profile is built on them.
 */
public class SessionComms extends CommManager {

    // whole numbers stay whole
    private static final Gson GSON = new GsonBuilder().setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE).create();

    private final GroovyEvaluator evaluator;

    SessionComms(GroovyEvaluator evaluator) {
        this.evaluator = evaluator;
    }

    /**
     * Opens a comm to the frontend's {@code target}. {@code receiver} gets the data
     * of each message that comes back, in between cells, as if in a cell.
     */
    public Channel open(String target, Map<String, ?> data, Map<String, Object> metadata,
                        Consumer<Map<String, Object>> receiver) {
        MapComm comm = new MapComm(this, UUID.randomUUID().toString().replace("-", ""), target, receiver);
        registerComm(comm);
        if (iopub != null) {
            iopub.sendMessage(new Message<>(context, CommOpenCommand.MESSAGE_TYPE,
                    new CommOpenCommand(comm.getID(), target, json(data)), null, metadata));
        }
        return new Channel(comm);
    }

    /** What's sent in answer to a message belongs to it, not to the cell run last. */
    @Override
    public void handleCommMsgCommand(ReplyEnvironment env, Message<CommMsgCommand> message) {
        MessageContext before = context;
        context = message;
        try {
            super.handleCommMsgCommand(env, message);
        } finally {
            context = before;
        }
    }

    private static JsonObject json(Map<String, ?> data) {
        return Json.of(data).getAsJsonObject();
    }

    /** One open comm, as cells see it. */
    public static final class Channel {

        private final MapComm comm;

        private Channel(MapComm comm) {
            this.comm = comm;
        }

        public String getId() {
            return comm.getID();
        }

        public void send(Map<String, ?> data) {
            comm.sendData(data);
        }

        public void close() {
            comm.close();
        }
    }

    private static final class MapComm extends Comm {

        private final SessionComms comms;
        private final Consumer<Map<String, Object>> receiver;

        MapComm(SessionComms comms, String id, String target, Consumer<Map<String, Object>> receiver) {
            super(comms, id, target);
            this.comms = comms;
            this.receiver = receiver;
        }

        void sendData(Map<String, ?> data) {
            if (comms.iopub != null) {
                send(json(data));
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        protected void onMessage(Message<CommMsgCommand> message) {
            Map<String, Object> data = GSON.fromJson(message.getContent().getData(), Map.class);
            comms.evaluator.callback(() -> receiver.accept(data));
        }

        @Override
        protected void onClose(Message<CommCloseCommand> message, boolean sending) {
            // nothing to release
        }
    }
}
