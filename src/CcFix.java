import java.lang.reflect.Method;

public class CcFix {

    static void exemptions() {
        try {
            Class<?> vm = Class.forName("dalvik.system.VMRuntime");
            Object rt = vm.getMethod("getRuntime").invoke(null);
            vm.getMethod("setHiddenApiExemptions", String[].class).invoke(rt, (Object) new String[]{"L"});
        } catch (Throwable t) {
            System.out.println("[!] exemptions: " + t);
        }
    }

    static Object loader() throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        Object b = sm.getMethod("getService", String.class).invoke(null, "carrier_config");
        if (b == null) throw new IllegalStateException("no carrier_config service");
        Class<?> stub = Class.forName("com.android.internal.telephony.ICarrierConfigLoader$Stub");
        return stub.getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, b);
    }

    public static void main(String[] args) {
        try {
            exemptions();
            Object l = loader();
            Class<?> iface = Class.forName("com.android.internal.telephony.ICarrierConfigLoader");

            System.out.println("=== ICarrierConfigLoader methods ===");
            for (Method m : iface.getMethods()) {
                String n = m.getName();
                if (n.toLowerCase().contains("override") || n.toLowerCase().contains("config")) {
                    System.out.println("  " + n + " : " + m.getReturnType().getSimpleName()
                            + " (" + java.util.Arrays.toString(m.getParameterTypes()) + ")");
                }
            }

            if (args.length > 0 && args[0].equals("set")) {
                int subId = Integer.parseInt(args[1]);
                String key = args[2];
                // 逗号分隔的整数
                String[] parts = args[3].split(",");
                int[] vals = new int[parts.length];
                for (int i = 0; i < parts.length; i++) vals[i] = Integer.parseInt(parts[i].trim());

                Class<?> pbClass = Class.forName("android.os.PersistableBundle");
                Object pb = pbClass.getConstructor().newInstance();
                pbClass.getMethod("putIntArray", String.class, int[].class).invoke(pb, key, vals);

                Method ov = null;
                for (Method m : iface.getMethods()) {
                    if (m.getName().equals("overrideConfig")) {
                        // 优先 2 参数版本
                        if (m.getParameterCount() == 2) { ov = m; break; }
                        if (ov == null) ov = m;
                    }
                }
                if (ov == null) {
                    System.out.println("[!] overrideConfig not found");
                    return;
                }
                System.out.println("[i] overrideConfig" + java.util.Arrays.toString(ov.getParameterTypes())
                        + " subId=" + subId + " " + key + "=" + java.util.Arrays.toString(vals));
                boolean persistent = args.length > 4 && args[4].equals("1");
                System.out.println("[i] persistent=" + persistent);
                try {
                    Object r = ov.getParameterCount() == 2 ? ov.invoke(l, subId, pb) : ov.invoke(l, subId, pb, persistent);
                    System.out.println("[OK] override returned " + r);
                } catch (Throwable t) {
                    System.out.println("[ERR] " + (t.getCause() != null ? t.getCause() : t));
                }
            }
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            System.out.println("[FATAL] " + c);
            c.printStackTrace(System.out);
        }
    }
}
