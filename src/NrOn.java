import java.lang.reflect.Method;

public class NrOn {

    // TelephonyManager.ALLOWED_NETWORK_TYPES_REASON_*
    static final String[] REASON_NAME = {
            "USER", "POWER", "CARRIER", "ENABLE_2G", "UNKNOWN4"
    };

    static void exemptions() {
        try {
            Class<?> vm = Class.forName("dalvik.system.VMRuntime");
            Object rt = vm.getMethod("getRuntime").invoke(null);
            Method m = vm.getMethod("setHiddenApiExemptions", String[].class);
            m.invoke(rt, (Object) new String[]{"L"});
            System.out.println("[i] hidden-api exemptions set");
        } catch (Throwable t) {
            System.out.println("[!] exemptions failed: " + t);
        }
    }

    static Object phone() throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        Object b = sm.getMethod("getService", String.class).invoke(null, "phone");
        if (b == null) throw new IllegalStateException("no phone service");
        Class<?> stub = Class.forName("com.android.internal.telephony.ITelephony$Stub");
        return stub.getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, b);
    }

    static String raf(long v) {
        StringBuilder sb = new StringBuilder();
        long[] bits = {1L << 19, 1L << 18, 1L << 14, 1L << 16, 1L << 3, 1L << 15};
        String[] names = {"NR", "LTE_CA", "LTE", "GSM", "UMTS", "HSPAP"};
        for (int i = 0; i < bits.length; i++) {
            if ((v & bits[i]) != 0) sb.append(names[i]).append("|");
        }
        return sb.length() == 0 ? "(none)" : sb.toString();
    }

    public static void main(String[] args) {
        try {
            exemptions();
            Object tel = phone();
            Class<?> iface = Class.forName("com.android.internal.telephony.ITelephony");

            System.out.println("=== methods mentioning AllowedNetworkTypes / NetworkTypeBitMask ===");
            for (Method m : iface.getMethods()) {
                String n = m.getName();
                if (n.contains("AllowedNetworkTypes") || n.contains("NetworkTypeBitMask")
                        || n.contains("AllowedNetworkTypesBitmap")) {
                    System.out.println("  " + n + " : " + m.getReturnType().getSimpleName()
                            + " (" + java.util.Arrays.toString(m.getParameterTypes()) + ")");
                }
            }

            if (args.length == 0 || args[0].equals("probe")) {
                int subId = args.length > 1 ? Integer.parseInt(args[1]) : 1;
                System.out.println("=== per-reason allowed bitmaps for subId=" + subId + " ===");
                Method g = null;
                for (Method m : iface.getMethods()) {
                    if (m.getName().equals("getAllowedNetworkTypesForReason")) { g = m; break; }
                }
                if (g != null) {
                    for (int reason = 0; reason < 5; reason++) {
                        try {
                            Object r = g.invoke(tel, subId, reason);
                            long v = ((Number) r).longValue();
                            System.out.println("  reason " + reason + " " + REASON_NAME[reason] + " = "
                                    + String.format("0x%x", v) + " raf=" + raf(v)
                                    + ((v & (1L << 19)) != 0 ? "  << HAS_NR" : ""));
                        } catch (Throwable t) {
                            System.out.println("  reason " + reason + " -> ERR " + t.getCause());
                        }
                    }
                } else {
                    System.out.println("  [!] getAllowedNetworkTypesForReason not present");
                }
                return;
            }

            if (args[0].equals("set")) {
                int subId = Integer.parseInt(args[1]);
                int reason = Integer.parseInt(args[2]);
                long mask = Long.parseLong(args[3]);
                String pkg = args.length > 4 ? args[4] : "com.android.shell";
                Method s = null;
                for (Method m : iface.getMethods()) {
                    if (m.getName().equals("setAllowedNetworkTypesForReason")) {
                        s = m;
                        break;
                    }
                }
                if (s == null) {
                    System.out.println("[!] setAllowedNetworkTypesForReason not present");
                    return;
                }
                System.out.println("[i] calling setAllowedNetworkTypesForReason(" + subId + ","
                        + reason + ",0x" + Long.toHexString(mask) + ",\"" + pkg + "\")");
                Object ret;
                if (s.getParameterCount() == 4) {
                    ret = s.invoke(tel, subId, reason, mask, pkg);
                } else {
                    ret = s.invoke(tel, subId, reason, mask);
                }
                System.out.println("[OK] returned " + ret);
                return;
            }
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            System.out.println("[FATAL] " + c);
            c.printStackTrace(System.out);
        }
    }
}
