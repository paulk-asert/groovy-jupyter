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
import org.codehaus.groovy.runtime.MethodClosure;
import org.codehaus.groovy.runtime.typehandling.DefaultTypeTransformation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 *   <li>{@code live: true}: it can be changed at any time, else only before the profile loads</li>
 * </ul>
 * A live setting's declaration can't use the library, which hasn't been grabbed yet. So a later cell, one that can, says how to
 * read and change it, and that also gives it the value it was declared with, or was asked for:
 * <pre>{@code
 * setting 'backend', get: { Library.backend() }, set: { Library.useBackend(it) }, note: 'tensors made before stay where they are'
 * }</pre>
 * {@code note} is what to say after a change. {@code choices} and {@code initial} can be given again here, if the library knows better,
 * and here {@code choices} can also be a closure, for a list that changes.
 * <p>
 * The value is the first there is of: what {@link Notebook#profileSettings(Map, String)} asked for, the variable, the
 * property, the environment variable, and the default. It's settled when the profile loads, unless it's live.
 * <p>
 * Settings cells run before the profile's others, and also when it's only asked what its settings are. So each has a scope
 * of its own, sees none of the session's variables, and should do nothing but declare settings, and methods for working them out.
 */
public final class ProfileSettings {

    private static final Set<String> OPTIONS = Set.of("choices", "initial", "variable", "property", "env", "shown", "live");
    private static final Set<String> LIVE_OPTIONS = Set.of("get", "set", "note", "choices", "initial");

    /** A setting, as declared. */
    private record Setting(String name, String description, Map<String, ?> options) {

        String text(String option) {
            Object value = options.get(option);
            return value == null ? null : value.toString();
        }

        Collection<?> choices() {
            return (Collection<?>) (options.get("choices") instanceof Closure<?> closure ? closure.call() : options.get("choices"));
        }

        boolean isLive() {
            return Boolean.TRUE.equals(options.get("live"));
        }

        /** Whether it's known how to change it, which is once the profile has its library. */
        boolean isConnected() {
            return options.get("set") != null;
        }

        /** What the library says it is now, as the choice that's for: a library may have an enum, say. */
        Object current() {
            Object value = plain(((Closure<?>) options.get("get")).call());
            Object choice = matching(choices(), value);
            return choice == null ? value : choice;
        }

        void change(Object value) {
            ((Closure<?>) options.get("set")).call(value);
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
    private final Set<String> provided = new HashSet<>();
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

    /** For a profile: how to read and change a setting it has declared as live, which also gives it its first value. */
    public static void setting(Map<String, ?> options, String name) {
        loading().connect(options, name);
    }

    /** For a profile: the value of a setting it has declared. */
    public static Object setting(String name) {
        return loading().value(name);
    }

    /**
     * For a profile: says which variables it's about to set, and methods to add, before it downloads anything, so that it never
     * replaces one of the user's. If they have one called that, loading stops, and says so.
     */
    public static void provides(String... names) {
        for (String name : names) {
            provides(name, null);
        }
    }

    /** As {@link #provides(String...)}, but one of the user's that {@code usable} says yes to is left for the profile to use. */
    public static void provides(String name, Closure<?> usable) {
        ProfileSettings loading = loading();
        Object theirs = GroovyEvaluator.current().getBinding().getVariables().get(name);
        if (theirs == null) {
            loading.provided.add(name);
        } else if (usable == null || !DefaultTypeTransformation.castToBoolean(usable.call(theirs))) {
            throw new IllegalStateException("the " + loading.profile + " profile calls what it adds " + name + ", and you already have a "
                    + (theirs instanceof MethodClosure ? "method" : theirs instanceof Closure ? "closure" : "variable") + " called that. Give yours another name, set "
                    + name + " = null, and load the profile again");
        }
    }

    /** The variables which are this profile's to set, rather than the user's. */
    Set<String> provided() {
        return provided;
    }

    private static ProfileSettings loading() {
        GroovyEvaluator evaluator = GroovyEvaluator.current();
        ProfileSettings loading = evaluator == null ? null : evaluator.getProfiles().loadingSettings();
        if (loading == null) {
            throw new IllegalStateException("setting(...) and provides(...) are for a profile to use as it loads; notebooks have profileSettings");
        }
        return loading;
    }

    private void declare(Map<String, ?> options, String name, String description) {
        if (values != null) {
            throw new IllegalStateException("the " + profile + " profile should declare '" + name + "' in a cell marked // %% settings");
        }
        checkOptions(options, OPTIONS, "a setting");
        if (options.get("choices") != null && !(options.get("choices") instanceof Collection<?>)) {
            throw new IllegalArgumentException("the choices for '" + name + "' should be a list");
        }
        if (settings.putIfAbsent(name, new Setting(name, description, options)) != null) {
            throw new IllegalStateException("the " + profile + " profile declares '" + name + "' twice");
        }
    }

    private void connect(Map<String, ?> options, String name) {
        Setting setting = find(name);
        checkOptions(options, LIVE_OPTIONS, "a live setting's second part");
        if (values == null || !setting.isLive()) {
            throw new IllegalStateException("the " + profile + " profile should declare '" + name
                    + "' with live: true in a cell marked // %% settings, then give its get and set in a later one");
        }
        if (!(options.get("get") instanceof Closure<?>) || !(options.get("set") instanceof Closure<?>)) {
            throw new IllegalArgumentException("'" + name + "' needs both get and set, as closures");
        }
        Map<String, Object> all = new LinkedHashMap<>(setting.options());
        all.putAll(options);
        Setting connected = new Setting(name, setting.description(), all);
        // checked again, as the choices may be fewer; and set without a get first, as a library may choose its own default then
        connected.change(checked(connected, new Value(values.get(name), null)));
        settings.put(name, connected);
    }

    private static void checkOptions(Map<String, ?> options, Set<String> known, String of) {
        for (String option : options.keySet()) {
            if (!known.contains(option)) {
                throw new IllegalArgumentException(of + " has no option '" + option + "': there are "
                        + String.join(", ", known.stream().sorted().toList()));
            }
        }
    }

    /** Once the profile has run, every live setting should be one that can be changed. */
    void checkConnected() {
        for (Setting setting : settings.values()) {
            if (setting.isLive() && !setting.isConnected()) {
                throw new IllegalStateException("the " + profile + " profile says '" + setting.name() + "' is live, but gives no get and set for it");
            }
        }
    }

    private Object value(String name) {
        Setting setting = find(name);
        if (values == null) {
            throw new IllegalStateException("'" + name + "' has no value yet: read it in a cell after // %% settings");
        }
        return valueNow(setting);
    }

    private Object valueNow(Setting setting) {
        return setting.isConnected() ? setting.current() : values.get(setting.name());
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
            settled.put(setting.name(), firstValue(setting, asked, variables));
        }
        values = settled;
    }

    private Object firstValue(Setting setting, Map<String, Object> asked, Map<?, ?> variables) {
        Value given = given(setting, asked, variables);
        return checked(setting, given != null ? given : new Value(setting.initial(), "its default here"));
    }

    /** The changes with each value checked, and null for one that puts a default back. */
    Map<String, Object> check(Map<String, ?> changes) {
        Map<String, Object> checked = new LinkedHashMap<>();
        changes.forEach((name, value) -> checked.put(name, checked(find(name), new Value(isSet(value) ? plain(value) : null, null))));
        return checked;
    }

    /**
     * Changes the live settings, once the profile has loaded. For the others, asking for what's there already is fine, as when a
     * cell is run again, but asking for anything else is an error, and then nothing changes.
     */
    void change(Map<String, Object> changes, Map<String, Object> asked, Map<?, ?> variables) {
        Map<Setting, Object> live = new LinkedHashMap<>();
        changes.forEach((name, value) -> {
            Setting setting = find(name);
            if (setting.isConnected()) {
                live.put(setting, value == null ? firstValue(setting, Map.of(), variables) : value);
            } else if (value == null ? asked.containsKey(name) : !value.equals(values.get(name))) {
                throw new IllegalStateException("the " + profile + " profile has loaded, with " + name + ": "
                        + setting.show(values.get(name)) + ". To change that, restart the kernel, and set it before loading the profile");
            }
        });
        live.forEach((setting, value) -> {
            if (!Objects.equals(value, setting.current())) {
                setting.change(value);
                if (setting.text("note") != null) {
                    System.out.println("note: " + setting.text("note"));
                }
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
        Object match = matching(choices, value);
        if (match != null) {
            return match;
        }
        throw new IllegalArgumentException("the " + profile + " profile's " + setting.name() + " can't be " + setting.show(value)
                + (given.from() == null ? "" : " (" + given.from() + ")") + ". The choices: " + list(choices));
    }

    private static Object matching(Collection<?> choices, Object value) {
        if (choices != null && value != null) {
            for (Object choice : choices) {
                if (choice.equals(value) || choice.toString().equalsIgnoreCase(value.toString())) {
                    return plain(choice);
                }
            }
        }
        return null;
    }

    /** The settings as table rows, with the values they have or, before the profile loads, would have. */
    List<Map<String, Object>> rows(Map<String, Object> asked, Map<?, ?> variables) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Setting setting : settings.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("profile", profile);
            row.put("setting", setting.name());
            row.put("value", values != null ? setting.show(valueNow(setting)) : expected(setting, asked, variables));
            Collection<?> choices = setting.choices();
            row.put("choices", choices == null ? "any" : list(choices));
            row.put("description", setting.description());
            row.put("change", setting.isLive() ? "any time" : values != null ? "after a restart" : "before loading");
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
