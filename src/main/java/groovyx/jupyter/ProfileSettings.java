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

import groovy.lang.Closure;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What can be set about one profile. The profile declares each setting in a cell marked {@code // %% settings}:
 * <pre>{@code
 * // %% settings
 * setting 'driver', 'the TornadoVM driver to grab', choices: ['metal', 'cuda', 'opencl'],
 *         variable: 'tornadoDriver', env: 'GROOVY_JUPYTER_TORNADO_DRIVER', initial: { guessDriver() }
 * }</pre>
 * and reads it in a later one, with {@code setting('driver')}. The options, all optional:
 * <ul>
 *   <li>{@code choices}: a list of the values it can have, else any will do. Text matches a choice whatever its case,
 *       and so do {@code 'true'} and {@code 'false'}, so a value is always one of these</li>
 *   <li>{@code variable}, {@code property}, {@code env}: a session variable, system property and environment variable
 *       it can come from</li>
 *   <li>{@code initial}: the default, or a closure to work it out</li>
 *   <li>{@code shown}: a closure from the value to what to show of it, for one that can hold a password</li>
 * </ul>
 * The value is the first there is of: what {@link Notebook#profileSettings(Map, String)} asked for, the variable, the
 * property, the environment variable, and the default. It's settled when the profile loads.
 * <p>
 * Settings cells run before the profile's others, and also when it's only asked what its settings are. So each has a scope
 * of its own, sees none of the session's variables, and should do nothing but declare settings, and methods for working them out.
 */
public final class ProfileSettings {

    private static final Set<String> OPTIONS = Set.of("choices", "initial", "variable", "property", "env", "shown");

    /** A setting, as declared. */
    private record Setting(String name, String description, Map<String, ?> options) {

        String text(String option) {
            Object value = options.get(option);
            return value == null ? null : value.toString();
        }

        Collection<?> choices() {
            return (Collection<?>) options.get("choices");
        }

        Object initial() {
            return plain(options.get("initial") instanceof Closure<?> closure ? closure.call() : options.get("initial"));
        }

        /** The value, without what shouldn't be seen: a notebook is saved with its outputs. */
        Object show(Object value) {
            return value != null && options.get("shown") instanceof Closure<?> shown ? plain(shown.call(value)) : value;
        }
    }

    /** A setting's value, and where it's from. */
    private record Value(Object value, String from) {
    }

    private final String profile;
    private final Map<String, Setting> settings = new LinkedHashMap<>();
    private Map<String, Object> values; // null until the profile loads

    ProfileSettings(String profile) {
        this.profile = profile;
    }

    /** For a profile: declares a setting. */
    public static void setting(Map<String, ?> options, String name, String description) {
        loading().declare(options, name, description);
    }

    /** For a profile: declares a setting which can have any value, and has none by default. */
    public static void setting(String name, String description) {
        setting(Map.of(), name, description);
    }

    /** For a profile: the value of a setting it has declared. */
    public static Object setting(String name) {
        return loading().value(name);
    }

    private static ProfileSettings loading() {
        GroovyEvaluator evaluator = GroovyEvaluator.current();
        ProfileSettings loading = evaluator == null ? null : evaluator.getProfiles().loadingSettings();
        if (loading == null) {
            throw new IllegalStateException("setting(...) is for a profile to use as it loads; notebooks have profileSettings");
        }
        return loading;
    }

    private void declare(Map<String, ?> options, String name, String description) {
        if (values != null) {
            throw new IllegalStateException("the " + profile + " profile should declare '" + name + "' in a cell marked // %% settings");
        }
        for (String option : options.keySet()) {
            if (!OPTIONS.contains(option)) {
                throw new IllegalArgumentException("a setting has no option '" + option + "': there are "
                        + String.join(", ", OPTIONS.stream().sorted().toList()));
            }
        }
        if (options.get("choices") != null && !(options.get("choices") instanceof Collection<?>)) {
            throw new IllegalArgumentException("the choices for '" + name + "' should be a list");
        }
        if (settings.putIfAbsent(name, new Setting(name, description, options)) != null) {
            throw new IllegalStateException("the " + profile + " profile declares '" + name + "' twice");
        }
    }

    private Object value(String name) {
        Setting setting = find(name);
        if (values == null) {
            throw new IllegalStateException("'" + name + "' has no value yet: read it in a cell after // %% settings");
        }
        return values.get(setting.name());
    }

    boolean isEmpty() {
        return settings.isEmpty();
    }

    private Setting find(String name) {
        Setting setting = settings.get(name);
        if (setting == null) {
            throw new IllegalArgumentException("the " + profile + " profile has no " + (settings.isEmpty() ? "settings"
                    : "setting '" + name + "': there's " + String.join(", ", settings.keySet())));
        }
        return setting;
    }

    /** Settles every value, as the profile loads. */
    void settle(Map<String, Object> asked, Map<?, ?> variables) {
        Map<String, Object> settled = new LinkedHashMap<>();
        asked.keySet().forEach(this::find); // asked of another version, perhaps
        for (Setting setting : settings.values()) {
            Value given = given(setting, asked, variables);
            if (given == null) {
                given = new Value(setting.initial(), "its default here");
            }
            settled.put(setting.name(), checked(setting, given));
        }
        values = settled;
    }

    /** The changes with each value checked, and null for one that puts a default back. */
    Map<String, Object> check(Map<String, ?> changes) {
        Map<String, Object> checked = new LinkedHashMap<>();
        changes.forEach((name, value) -> checked.put(name, checked(find(name), new Value(isSet(value) ? plain(value) : null, null))));
        return checked;
    }

    /** Once it's loaded, asking for what's there already is fine, as when a cell is run again, but not for anything else. */
    void refuseChanges(Map<String, Object> changes, Map<String, Object> asked) {
        changes.forEach((name, value) -> {
            if (value == null ? asked.containsKey(name) : !value.equals(values.get(name))) {
                throw new IllegalStateException("the " + profile + " profile has loaded, with " + name + ": "
                        + find(name).show(values.get(name)) + ". To change that, restart the kernel, and set it before loading the profile");
            }
        });
    }

    private static Value given(Setting setting, Map<String, Object> asked, Map<?, ?> variables) {
        List<Value> places = new ArrayList<>();
        places.add(new Value(asked.get(setting.name()), "profileSettings"));
        String variable = setting.text("variable");
        if (variable != null) {
            places.add(new Value(variables.get(variable), variable));
        }
        String property = setting.text("property");
        if (property != null) {
            places.add(new Value(System.getProperty(property), property));
        }
        String env = setting.text("env");
        if (env != null) {
            places.add(new Value(System.getenv(env), env));
        }
        for (Value place : places) {
            if (isSet(place.value())) {
                return new Value(plain(place.value()), place.from());
            }
        }
        return null;
    }

    private Object checked(Setting setting, Value given) {
        Collection<?> choices = setting.choices();
        Object value = given.value();
        if (value == null || choices == null) {
            return value;
        }
        for (Object choice : choices) {
            if (choice.equals(value) || choice.toString().equalsIgnoreCase(value.toString())) {
                return plain(choice);
            }
        }
        throw new IllegalArgumentException("the " + profile + " profile's " + setting.name() + " can't be " + setting.show(value)
                + (given.from() == null ? "" : " (" + given.from() + ")") + ". The choices: " + list(choices));
    }

    /** The settings as table rows, with the values they have or, before the profile loads, would have. */
    List<Map<String, Object>> rows(Map<String, Object> asked, Map<?, ?> variables) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Setting setting : settings.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("profile", profile);
            row.put("setting", setting.name());
            row.put("value", values != null ? setting.show(values.get(setting.name())) : expected(setting, asked, variables));
            row.put("choices", setting.choices() == null ? "any" : list(setting.choices()));
            row.put("description", setting.description());
            row.put("change", values != null ? "after a restart" : "before loading");
            rows.add(row);
        }
        return rows;
    }

    private static Object expected(Setting setting, Map<String, Object> asked, Map<?, ?> variables) {
        Value given = given(setting, asked, variables);
        if (given != null) {
            return setting.show(given.value());
        }
        try {
            return setting.show(setting.initial());
        } catch (Exception | LinkageError e) {
            return "known once loaded";
        }
    }

    private static String list(Collection<?> choices) {
        return String.join(", ", choices.stream().map(String::valueOf).toList());
    }

    private static boolean isSet(Object value) {
        return value != null && !(value instanceof CharSequence text && text.toString().isBlank());
    }

    /** A GString as the string it stands for. */
    private static Object plain(Object value) {
        return value instanceof CharSequence ? value.toString() : value;
    }
}
