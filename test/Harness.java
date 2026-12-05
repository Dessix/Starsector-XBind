import java.lang.instrument.Instrumentation;
import java.lang.reflect.*;
import java.util.*;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.ModManagerAPI;
import com.fs.starfarer.api.ModSpecAPI;
import com.fs.starfarer.api.SettingsAPI;
import patchlib.agent.AgentMain;
import patchlib.agent.patch.PatchInstaller;
import patchlib.agent.scan.*;
import patchlib.agent.spec.PatchHandlerSpec;
import patchlib.api.PatchLib;
import patchlib.api.PatchLibImpl;
import patchlib.api.data.ClassData;
import patchlib.api.match.StaticType;
import patchlib.api.query.ClassQuery;
import patchlib.api.query.MethodQuery;

/**
 * Runs the real PatchLib agent on the real game jars outside the game and checks what TabKeyPatch does to the
 * game's key check. Started by run.ps1 with -javaagent:PatchLibAgent.jar from a folder holding copies of
 * starfarer_obf.jar, starfarer.api.jar and fs.common_obf.jar (PatchLib discovers the game jars in the working folder).
 * Arguments: mod folder, mod jar relative to it, kotlin-stdlib.jar.
 */
public class Harness {
    /** Same checks, in the same order, as com.fs.starfarer.loading.scripts.ScriptClassLoader.loadClass in 0.98.5a-RC9. */
    static class Filter extends ClassLoader {
        Filter(ClassLoader p) { super(p); }
        static final Set<String> IO_OK = new HashSet<>(Arrays.asList("java.io.BufferedInputStream","java.io.BufferedReader","java.io.FilterInputStream","java.io.InputStreamReader","java.io.Reader","java.io.Serializable","java.io.InvalidClassException","java.io.ObjectStreamException","java.io.InputStream","java.io.IOException","java.io.PrintStream","java.io.PrintWriter","java.io.ByteArrayInputStream","java.io.FilterOutputStream","java.io.OutputStream","java.io.Closeable","java.io.Flushable","java.nio.ByteBuffer","java.nio.CharBuffer","java.nio.IntBuffer","java.io.StringReader","java.io.FileReader","java.lang.Class"));
        static final Set<String> REFL_OK = new HashSet<>(Arrays.asList("java.lang.reflect.AnnotatedElement","java.lang.reflect.InvocationTargetException","java.lang.reflect.Type","java.lang.reflect.GenericDeclaration"));
        @Override public Class<?> loadClass(String n, boolean r) throws ClassNotFoundException {
            if ((n.startsWith("java.io") || n.startsWith("java.nio.file.File")) && !IO_OK.contains(n)) throw new SecurityException("File access and reflection are not allowed to scripts.");
            if (n.startsWith("javax.script")) throw new SecurityException("javax.script access not allowed to scripts.");
            if (n.startsWith("java.util.prefs")) throw new SecurityException("java preferences access not allowed to scripts.");
            if (n.startsWith("java.lang.reflect") && !REFL_OK.contains(n)) throw new SecurityException("File access and reflection are not allowed to scripts. (" + n + ")");
            if (n.equals("sun.reflect.misc.MethodUtil")) throw new SecurityException("File access and reflection are not allowed to scripts. (" + n + ")");
            return super.loadClass(n, r);
        }
    }

    @SuppressWarnings("unchecked")
    static <T> T fake(Class<T> type, Map<String, Object> answers) {
        return (T) Proxy.newProxyInstance(Harness.class.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            if (answers.containsKey(m.getName())) return answers.get(m.getName());
            if (m.getName().equals("toString")) return "fake " + type.getSimpleName();
            if (m.getName().equals("hashCode")) return System.identityHashCode(p);
            if (m.getName().equals("equals")) return p == a[0];
            Class<?> r = m.getReturnType();
            if (r == boolean.class) return false;
            if (r == int.class) return 0; if (r == long.class) return 0L; if (r == float.class) return 0f; if (r == double.class) return 0d;
            return null;
        });
    }

    static final String[] NAMES = {"CORE_CHARACTER","CORE_FLEET","CORE_REFIT","CORE_CARGO","CORE_MAP","CORE_INTEL","CORE_OUTPOSTS"};
    static final int[] DEFAULTS = {46, 33, 19, 23, 15, 18, 32};
    static final String[] KEY_TYPES = {"KEY_DOWN", "KEY_UP", "KEY_REPEAT"};
    static Class<?> controls, enumCls, modeCls, evCls;
    static Method match, keyName;
    static Object[] modes, allControls;

    static Object event(String cls, String type, int value) throws Exception {
        Class<?> ec = Class.forName("com.fs.starfarer.api.input.InputEventClass"), et = Class.forName("com.fs.starfarer.api.input.InputEventType");
        return evCls.getConstructor(ec, et, int.class, int.class, int.class, char.class)
            .newInstance(Enum.valueOf((Class) ec, cls), Enum.valueOf((Class) et, type), 0, 0, value, 'x');
    }

    /** Answers of the key check for every control x mode x key event type x key code 1..255, plus mouse buttons, plus the key names. */
    static BitSet table(List<String> namesOut) throws Exception {
        BitSet bits = new BitSet(); int n = 0;
        for (Object control : allControls) {
            for (Object mode : modes) {
                for (String type : KEY_TYPES) for (int k = 1; k < 256; k++) { if ((Boolean) match.invoke(null, event("KEYBOARD_EVENT", type, k), mode, control)) bits.set(n); n++; }
                for (String type : new String[]{"MOUSE_DOWN", "MOUSE_UP"}) for (int b = 0; b < 3; b++) { if ((Boolean) match.invoke(null, event("MOUSE_EVENT", type, b), mode, control)) bits.set(n); n++; }
            }
            if (namesOut != null) namesOut.add((String) keyName.invoke(null, control));
        }
        return bits;
    }

    /** What the table must be when tab control i answers to keys[i] instead of DEFAULTS[i] and nothing else changes. */
    static BitSet expected(BitSet base, int[] keys) {
        BitSet bits = (BitSet) base.clone(); int n = 0;
        for (Object control : allControls) {
            int tab = Arrays.asList(NAMES).indexOf(((Enum<?>) control).name());
            for (int m = 0; m < modes.length; m++) {
                for (int t = 0; t < KEY_TYPES.length; t++) {
                    if (tab >= 0 && keys[tab] != DEFAULTS[tab]) {
                        boolean typeMatches = base.get(n + DEFAULTS[tab] - 1);   // the original's answer for its own key under this mode and event type
                        for (int k = 1; k < 256; k++) bits.set(n + k - 1, typeMatches && k == keys[tab]);
                    }
                    n += 255;
                }
                n += 6;
            }
        }
        return bits;
    }

    public static void main(String[] a) throws Exception {
        java.io.File modDir = new java.io.File(a[0]);
        Map<String, Object> mod = new HashMap<>();
        mod.put("getJars", Arrays.asList(a[1])); mod.put("getPath", modDir.getPath()); mod.put("getName", "XBind"); mod.put("getId", "xbind");
        Map<String, Object> mm = new HashMap<>(); mm.put("getEnabledModsCopy", Arrays.asList(fake(ModSpecAPI.class, mod)));
        Map<String, Object> st = new HashMap<>(); st.put("getModManager", fake(ModManagerAPI.class, mm));
        Global.setSettings(fake(SettingsAPI.class, st));

        ClassLoader modCL = new java.net.URLClassLoader(new java.net.URL[]{ new java.io.File(modDir, a[1]).toURI().toURL(), new java.io.File(a[2]).toURI().toURL() }, new Filter(Harness.class.getClassLoader()));

        // The game has the control table loaded and filled long before mods start: do the same, so the patch arrives by retransformation.
        controls = Class.forName("com.fs.starfarer.title.new.super");
        enumCls = Class.forName("com.fs.starfarer.title.new.super$oo");
        modeCls = Class.forName("com.fs.starfarer.title.new.super$o");
        evCls = Class.forName("com.fs.starfarer.util.oOOO.C");
        modes = modeCls.getEnumConstants(); allControls = enumCls.getEnumConstants();
        controls.getMethod("\u00d600000").invoke(null);   // the game's "set defaults and rebuild index"
        match = controls.getMethod("super", evCls, modeCls, enumCls);
        keyName = controls.getMethod("String", enumCls);
        for (int i = 0; i < 7; i++) {
            int d = (Integer) controls.getMethod("\u00d500000", enumCls).invoke(null, Enum.valueOf((Class) enumCls, NAMES[i]));
            if (d != DEFAULTS[i]) throw new AssertionError("default of " + NAMES[i] + " is " + d);
        }
        System.out.println("mode names: " + Arrays.toString(modes) + ", defaults confirmed: " + Arrays.toString(DEFAULTS));
        List<String> baseNames = new ArrayList<>();
        BitSet base = table(baseNames);
        System.out.println("baseline: " + allControls.length + " controls, " + base.cardinality() + " matching (control, mode, event) combinations");

        // PatchLib's own start-up (AgentMain.init), without the preload of every game class.
        Field f = AgentMain.class.getDeclaredField("instrumentation"); f.setAccessible(true);
        Instrumentation inst = (Instrumentation) f.get(null);
        if (inst == null) throw new AssertionError("run with -javaagent:PatchLibAgent.jar");
        DiscoveryData data = new ClassDiscoverer().discover();
        ClassScanner scanner = new ClassScanner(data, modCL);
        PatchLibImpl.init(scanner);
        List<PatchHandlerSpec> specs = new PatchScanner(scanner).scan();
        System.out.println("patch handlers found by PatchLib: " + specs.size());
        if (specs.size() != 3) throw new AssertionError("expected 3 handlers (2 tab key, 1 panel key)");

        // What the @Patch class match selects among all game classes.
        List<ClassData> hit = PatchLib.scan(ClassQuery.create().packageName("com.fs.starfarer.title").packageRecursive(true)
            .hasMethod(MethodQuery.create().staticType(StaticType.STATIC).returnTypeName("boolean").parameterCount(3))
            .hasMethod(MethodQuery.create().staticType(StaticType.STATIC).returnTypeName("java.util.Map").parameterCount(0)).build());
        for (ClassData c : hit) System.out.println("class match selects: " + c.type().getName());
        if (hit.size() != 1 || hit.get(0).type() != controls) throw new AssertionError("class match is not exactly the control table");

        new PatchInstaller().install(inst, modCL, specs, data);

        Class<?> keysCls = Class.forName("xbind.TabKeys", true, modCL), patchCls = Class.forName("xbind.TabKeyPatch", true, modCL);
        Object keysObj = keysCls.getField("INSTANCE").get(null);
        Method setKeys = keysCls.getMethod("setKeys", int[].class);

        if (!table(null).equals(base)) throw new AssertionError("default keys must change nothing");
        if (!(Boolean) patchCls.getMethod("getActive").invoke(null)) throw new AssertionError("hook did not run: patch not installed");
        System.out.println("patch installed on the already loaded class; with default keys every answer is unchanged");

        int[][] rounds = {
            {46, 22, 33, 23, -1, 18, 32},   // Fleet->U, Refit->F (Fleet's old key), Map unbound
            {30, 31, 32, 33, 34, 35, 36},   // everything moved, onto keys other controls use
            {59, 60, 61, 62, 63, 64, 65},   // function keys
            DEFAULTS.clone(),
        };
        for (int[] keys : rounds) {
            setKeys.invoke(keysObj, (Object) keys);
            List<String> names = new ArrayList<>();
            BitSet got = table(names), want = expected(base, keys);
            if (!got.equals(want)) { BitSet x = (BitSet) got.clone(); x.xor(want); throw new AssertionError("differs at " + x.cardinality() + " entries for " + Arrays.toString(keys)); }
            StringBuilder labels = new StringBuilder();
            for (int c = 0; c < allControls.length; c++) {
                int tab = Arrays.asList(NAMES).indexOf(((Enum<?>) allControls[c]).name());
                String wantName = tab >= 0 && keys[tab] != DEFAULTS[tab] ? (keys[tab] > 0 ? org.lwjgl.input.Keyboard.getKeyName(keys[tab]) : null) : baseNames.get(c);
                if (!Objects.equals(names.get(c), wantName)) throw new AssertionError("key name of " + allControls[c] + " is " + names.get(c) + ", want " + wantName);
                if (tab >= 0) labels.append(names.get(c)).append(' ');
            }
            System.out.println("ok " + Arrays.toString(keys) + " -> label key names: " + labels);
        }

        // Switched off in PatchLib (what the mod does when every key is the default): original behaviour even with other keys set.
        setKeys.invoke(keysObj, (Object) rounds[0]);
        PatchLib.disablePatch(patchCls);
        if (!table(null).equals(base)) throw new AssertionError("disabled patch still changes answers");
        PatchLib.enablePatch(patchCls);
        if (!table(null).equals(expected(base, rounds[0]))) throw new AssertionError("re-enabled patch does not apply");
        System.out.println("PatchLib.disablePatch/enablePatch switch it off and on");
        System.out.println("mod classes loaded by " + patchCls.getClassLoader().getClass().getSimpleName() + " under the script-loader name filter");
        System.out.println("ALL OK");
    }
}
