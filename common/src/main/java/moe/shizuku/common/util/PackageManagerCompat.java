package moe.shizuku.common.util;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.UserHandle;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Package / permission queries that are routed through the framework client classes that are
 * shipped with the running system, instead of the prebuilt hidden API stubs (rikka.hidden).
 *
 * <p>Android 17 (API 37) reworked {@code IPackageManager} and {@code IPermissionManager} for
 * virtual device support: calls that were generated from the old AIDL (for example
 * {@code grantRuntimePermission(String, String, int)}) no longer line up with the system
 * server, which makes the authorization list come back empty and makes granting / revoking
 * silently fail.</p>
 *
 * <p>The framework classes (ApplicationPackageManager and friends) are compiled together with
 * the system they run on, so they always use the signature that the current system server
 * expects. Everything here falls back to the legacy stubs, and finally to the {@code pm}
 * command, so behavior on older releases is unchanged.</p>
 */
public final class PackageManagerCompat {

    private static final String TAG = "PackageManagerCompat";

    private static final String LEGACY_PACKAGE_MANAGER_APIS = "rikka.hidden.compat.PackageManagerApis";
    private static final String LEGACY_PERMISSION_MANAGER_APIS = "rikka.hidden.compat.PermissionManagerApis";

    private static final Object LOCK = new Object();

    private static final int MAX_RESOLVE_ATTEMPTS = 3;

    private static int sResolveAttempts;
    private static boolean sPackageManagerResolved;
    private static PackageManager sPackageManager;

    private PackageManagerCompat() {
    }

    /**
     * @return the framework {@link PackageManager} of this process, or {@code null} when it
     * cannot be created (for example in a process without an ActivityThread).
     */
    public static PackageManager getFrameworkPackageManager() {
        synchronized (LOCK) {
            if (sPackageManagerResolved) {
                return sPackageManager;
            }
            if (sResolveAttempts >= MAX_RESOLVE_ATTEMPTS) {
                return null;
            }
            sResolveAttempts++;
            sPackageManager = resolveFrameworkPackageManager();
            // Only remember a success, a failure may be caused by the system not being ready yet.
            sPackageManagerResolved = sPackageManager != null;
            Log.d(TAG, "framework PackageManager = " + sPackageManager
                    + " (attempt " + sResolveAttempts + ")");
            return sPackageManager;
        }
    }

    private static PackageManager resolveFrameworkPackageManager() {
        try {
            Class<?> activityThreadClass = Class.forName("android.app.ActivityThread");

            Object thread = activityThreadClass.getMethod("currentActivityThread").invoke(null);
            if (thread == null) {
                // The server is a plain app_process entry point, so there is no ActivityThread
                // yet. systemMain() only creates the system context, it does not attach to the
                // activity manager, therefore it is safe to use here.
                thread = activityThreadClass.getMethod("systemMain").invoke(null);
            }
            if (thread == null) {
                return null;
            }

            Object context = activityThreadClass.getMethod("getSystemContext").invoke(thread);
            if (context == null) {
                return null;
            }

            Object packageManager = Class.forName("android.content.Context")
                    .getMethod("getPackageManager")
                    .invoke(context);
            return packageManager instanceof PackageManager ? (PackageManager) packageManager : null;
        } catch (Throwable tr) {
            Log.w(TAG, "unable to create the framework PackageManager", tr);
            return null;
        }
    }

    public static List<PackageInfo> getInstalledPackages(long flags, int userId) {
        List<PackageInfo> frameworkResult = null;

        PackageManager packageManager = getFrameworkPackageManager();
        if (packageManager != null) {
            try {
                Method method = packageManager.getClass()
                        .getMethod("getInstalledPackagesAsUser", int.class, int.class);
                Object result = method.invoke(packageManager, (int) flags, userId);
                if (result instanceof List) {
                    //noinspection unchecked
                    frameworkResult = (List<PackageInfo>) result;
                }
            } catch (Throwable tr) {
                Log.w(TAG, "getInstalledPackagesAsUser(" + userId + ") failed", tr);
            }
        }

        if (frameworkResult != null && !frameworkResult.isEmpty()) {
            return frameworkResult;
        }

        // Public API, no hidden access involved, but it only covers the user this process
        // belongs to (which is the user the server is started in).
        if (userId == 0 && packageManager != null) {
            try {
                Method method = packageManager.getClass().getMethod("getInstalledPackages", int.class);
                Object result = method.invoke(packageManager, (int) flags);
                if (result instanceof List && !((List<?>) result).isEmpty()) {
                    //noinspection unchecked
                    frameworkResult = (List<PackageInfo>) result;
                }
            } catch (Throwable tr) {
                Log.w(TAG, "getInstalledPackages() failed", tr);
            }
        }

        if (frameworkResult != null && !frameworkResult.isEmpty()) {
            return frameworkResult;
        }

        List<PackageInfo> legacyResult = legacyGetInstalledPackages(flags, userId);
        if (legacyResult != null && !legacyResult.isEmpty()) {
            return legacyResult;
        }

        if (frameworkResult != null) {
            return frameworkResult;
        }
        return legacyResult != null ? legacyResult : Collections.<PackageInfo>emptyList();
    }

    public static PackageInfo getPackageInfo(String packageName, long flags, int userId) {
        PackageManager packageManager = getFrameworkPackageManager();
        if (packageManager != null) {
            try {
                Method method = packageManager.getClass()
                        .getMethod("getPackageInfoAsUser", String.class, int.class, int.class);
                Object result = method.invoke(packageManager, packageName, (int) flags, userId);
                if (result instanceof PackageInfo) {
                    return (PackageInfo) result;
                }
            } catch (InvocationTargetException e) {
                if (e.getCause() instanceof PackageManager.NameNotFoundException) {
                    return null;
                }
                Log.w(TAG, "getPackageInfoAsUser(" + packageName + ") failed", e.getCause());
            } catch (Throwable tr) {
                Log.w(TAG, "getPackageInfoAsUser(" + packageName + ") failed", tr);
            }
            if (userId == 0) {
                try {
                    return packageManager.getPackageInfo(packageName, (int) flags);
                } catch (PackageManager.NameNotFoundException e) {
                    return null;
                } catch (Throwable tr) {
                    Log.w(TAG, "getPackageInfo(" + packageName + ") failed", tr);
                }
            }
        }
        return legacyGetPackageInfo(packageName, flags, userId);
    }

    public static ApplicationInfo getApplicationInfo(String packageName, long flags, int userId) {
        PackageManager packageManager = getFrameworkPackageManager();
        if (packageManager != null) {
            try {
                Method method = packageManager.getClass()
                        .getMethod("getApplicationInfoAsUser", String.class, int.class, int.class);
                Object result = method.invoke(packageManager, packageName, (int) flags, userId);
                if (result instanceof ApplicationInfo) {
                    return (ApplicationInfo) result;
                }
            } catch (InvocationTargetException e) {
                if (e.getCause() instanceof PackageManager.NameNotFoundException) {
                    return null;
                }
                Log.w(TAG, "getApplicationInfoAsUser(" + packageName + ") failed", e.getCause());
            } catch (Throwable tr) {
                Log.w(TAG, "getApplicationInfoAsUser(" + packageName + ") failed", tr);
            }
            if (userId == 0) {
                try {
                    return packageManager.getApplicationInfo(packageName, (int) flags);
                } catch (PackageManager.NameNotFoundException e) {
                    return null;
                } catch (Throwable tr) {
                    Log.w(TAG, "getApplicationInfo(" + packageName + ") failed", tr);
                }
            }
        }
        return legacyGetApplicationInfo(packageName, flags, userId);
    }

    public static List<String> getPackagesForUid(int uid) {
        PackageManager packageManager = getFrameworkPackageManager();
        if (packageManager != null) {
            try {
                String[] packages = packageManager.getPackagesForUid(uid);
                if (packages != null) {
                    return Arrays.asList(packages);
                }
            } catch (Throwable tr) {
                Log.w(TAG, "getPackagesForUid(" + uid + ") failed", tr);
            }
        }
        return legacyGetPackagesForUid(uid);
    }

    public static int checkPermission(String permission, int uid) {
        PackageManager packageManager = getFrameworkPackageManager();
        if (packageManager != null) {
            try {
                List<String> packages = getPackagesForUid(uid);
                if (packages != null && !packages.isEmpty()) {
                    for (String packageName : packages) {
                        if (packageManager.checkPermission(permission, packageName)
                                == PackageManager.PERMISSION_GRANTED) {
                            return PackageManager.PERMISSION_GRANTED;
                        }
                    }
                    return PackageManager.PERMISSION_DENIED;
                }
            } catch (Throwable tr) {
                Log.w(TAG, "checkPermission(" + permission + ", " + uid + ") failed", tr);
            }
        }
        return legacyCheckPermission(permission, uid);
    }

    public static boolean grantRuntimePermission(String packageName, String permission, int userId) {
        return setRuntimePermission(packageName, permission, userId, true);
    }

    public static boolean revokeRuntimePermission(String packageName, String permission, int userId) {
        return setRuntimePermission(packageName, permission, userId, false);
    }

    private static boolean setRuntimePermission(String packageName, String permission, int userId,
                                                boolean grant) {
        PackageManager packageManager = getFrameworkPackageManager();
        if (packageManager != null) {
            try {
                Method method = packageManager.getClass().getMethod(
                        grant ? "grantRuntimePermission" : "revokeRuntimePermission",
                        String.class, String.class, UserHandle.class);
                method.invoke(packageManager, packageName, permission, userHandle(userId));
                Log.d(TAG, (grant ? "grant" : "revoke") + "RuntimePermission: "
                        + packageName + " " + permission + " user " + userId + " (framework)");
                return true;
            } catch (Throwable tr) {
                Log.w(TAG, (grant ? "grant" : "revoke") + "RuntimePermission(" + packageName
                        + ") through the framework failed", tr);
            }
        }

        if (legacySetRuntimePermission(packageName, permission, userId, grant)) {
            return true;
        }

        return execPm(packageName, permission, userId, grant);
    }

    private static UserHandle userHandle(int userId) throws Exception {
        Class<?> clazz = UserHandle.class;
        try {
            Method of = clazz.getMethod("of", int.class);
            Object handle = of.invoke(null, userId);
            if (handle instanceof UserHandle) {
                return (UserHandle) handle;
            }
        } catch (NoSuchMethodException ignored) {
        }

        Constructor<?> constructor = clazz.getDeclaredConstructor(int.class);
        constructor.setAccessible(true);
        return (UserHandle) constructor.newInstance(userId);
    }

    private static boolean execPm(String packageName, String permission, int userId, boolean grant) {
        try {
            List<String> command = new ArrayList<>();
            command.add("/system/bin/pm");
            command.add(grant ? "grant" : "revoke");
            command.add("--user");
            command.add(String.valueOf(userId));
            command.add(packageName);
            command.add(permission);

            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            int exitCode = process.waitFor();
            Log.d(TAG, "pm " + (grant ? "grant" : "revoke") + " " + packageName + " exit=" + exitCode);
            return exitCode == 0;
        } catch (Throwable tr) {
            Log.w(TAG, "pm command for " + packageName + " failed", tr);
            return false;
        }
    }

    // region legacy (rikka.hidden) fallbacks

    private static List<PackageInfo> legacyGetInstalledPackages(long flags, int userId) {
        try {
            Object result = callStatic(LEGACY_PACKAGE_MANAGER_APIS,
                    "getInstalledPackagesNoThrow", flags, userId);
            if (result instanceof List) {
                //noinspection unchecked
                return (List<PackageInfo>) result;
            }
        } catch (Throwable tr) {
            Log.w(TAG, "legacy getInstalledPackagesNoThrow failed", tr);
        }
        return null;
    }

    private static PackageInfo legacyGetPackageInfo(String packageName, long flags, int userId) {
        try {
            Object result = callStatic(LEGACY_PACKAGE_MANAGER_APIS,
                    "getPackageInfoNoThrow", packageName, flags, userId);
            if (result instanceof PackageInfo) {
                return (PackageInfo) result;
            }
        } catch (Throwable tr) {
            Log.w(TAG, "legacy getPackageInfoNoThrow failed", tr);
        }
        return null;
    }

    private static ApplicationInfo legacyGetApplicationInfo(String packageName, long flags, int userId) {
        try {
            Object result = callStatic(LEGACY_PACKAGE_MANAGER_APIS,
                    "getApplicationInfoNoThrow", packageName, flags, userId);
            if (result instanceof ApplicationInfo) {
                return (ApplicationInfo) result;
            }
        } catch (Throwable tr) {
            Log.w(TAG, "legacy getApplicationInfoNoThrow failed", tr);
        }
        return null;
    }

    private static List<String> legacyGetPackagesForUid(int uid) {
        try {
            Object result = callStatic(LEGACY_PACKAGE_MANAGER_APIS, "getPackagesForUidNoThrow", uid);
            if (result instanceof List) {
                //noinspection unchecked
                return (List<String>) result;
            }
        } catch (Throwable tr) {
            Log.w(TAG, "legacy getPackagesForUidNoThrow failed", tr);
        }
        return Collections.emptyList();
    }

    private static int legacyCheckPermission(String permission, int uid) {
        try {
            Object result = callStatic(LEGACY_PERMISSION_MANAGER_APIS, "checkPermission", permission, uid);
            if (result instanceof Integer) {
                return (Integer) result;
            }
        } catch (Throwable tr) {
            Log.w(TAG, "legacy checkPermission failed", tr);
        }
        return PackageManager.PERMISSION_DENIED;
    }

    private static boolean legacySetRuntimePermission(String packageName, String permission,
                                                      int userId, boolean grant) {
        try {
            callStatic(LEGACY_PERMISSION_MANAGER_APIS,
                    grant ? "grantRuntimePermission" : "revokeRuntimePermission",
                    packageName, permission, userId);
            return true;
        } catch (Throwable tr) {
            Log.w(TAG, "legacy " + (grant ? "grant" : "revoke") + "RuntimePermission failed", tr);
            return false;
        }
    }

    private static Object callStatic(String className, String methodName, Object... args) throws Exception {
        Class<?> clazz = Class.forName(className);
        for (Method method : clazz.getMethods()) {
            if (!method.getName().equals(methodName)) {
                continue;
            }
            Class<?>[] types = method.getParameterTypes();
            if (types.length != args.length) {
                continue;
            }
            boolean matched = true;
            for (int i = 0; i < types.length; i++) {
                Object arg = args[i];
                if (arg == null) {
                    if (types[i].isPrimitive()) {
                        matched = false;
                        break;
                    }
                    continue;
                }
                if (types[i].isPrimitive()) {
                    if (types[i] == long.class && arg instanceof Integer) {
                        continue;
                    }
                    if (types[i] == int.class && arg instanceof Integer) {
                        continue;
                    }
                    matched = false;
                    break;
                }
                if (!types[i].isInstance(arg)) {
                    matched = false;
                    break;
                }
            }
            if (matched) {
                return method.invoke(null, args);
            }
        }
        throw new NoSuchMethodException(className + "." + methodName);
    }

    // endregion
}