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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.lang.reflect.Array;
import java.util.Map;

/**
 * Groovy values as JSON. Not in {@link Notebook}: every cell imports that class's
 * members, and can't see the kernel's JSON classes in their signatures.
 */
final class Json {

    private Json() {
    }

    /** Maps, lists, arrays and scalars to JSON; GStrings and other CharSequences become strings. */
    static JsonElement of(Object value) {
        if (value == null) {
            return JsonNull.INSTANCE;
        }
        if (value instanceof JsonElement json) {
            return json;
        }
        if (value instanceof Map<?, ?> map) {
            JsonObject obj = new JsonObject();
            map.forEach((k, v) -> obj.add(String.valueOf(k), of(v)));
            return obj;
        }
        if (value instanceof Iterable<?> items) {
            JsonArray arr = new JsonArray();
            items.forEach(v -> arr.add(of(v)));
            return arr;
        }
        if (value.getClass().isArray()) {
            JsonArray arr = new JsonArray();
            for (int i = 0, n = Array.getLength(value); i < n; i++) {
                arr.add(of(Array.get(value, i)));
            }
            return arr;
        }
        if (value instanceof Number n) {
            return new JsonPrimitive(n);
        }
        if (value instanceof Boolean b) {
            return new JsonPrimitive(b);
        }
        return new JsonPrimitive(value.toString());
    }
}
