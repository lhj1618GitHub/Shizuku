package moe.shizuku.common.util;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Reflection limited to the platform signatures used by app/user discovery.
 *
 * <p>Android 17 (API 37) changed the return type of
 * {@code IPackageManager.getInstalledPackages(long, int)} from {@code ParceledListSlice} to
 * {@code PackageInfoList}, and changed the {@code IUserManager.getUsers} overload. Looking methods
 * up by name and parameter types (never by return type) lets the same code run on every supported
 * Android version without linking against a return type that only exists on newer platforms.
 */
final class PlatformApiReflection {

    private PlatformApiReflection() {
    }

    static Method installedPackagesMethod(Class<?> packageManager, boolean longFlags)
            throws NoSuchMethodException {
        // Resolving by parameters avoids encoding any particular return type in the bytecode.
        return packageManager.getMethod("getInstalledPackages",
                longFlags ? long.class : int.class, int.class);
    }

    static Object installedPackages(Method method, Object packageManager, long flags, int userId)
            throws Throwable {
        if (method.getParameterTypes()[0] == long.class) {
            return invoke(method, packageManager, Long.valueOf(flags), Integer.valueOf(userId));
        }
        if (flags < Integer.MIN_VALUE || flags > 0xffff_ffffL) {
            throw new IllegalArgumentException("Package flags do not fit the legacy 32-bit API: "
                    + Long.toHexString(flags));
        }
        return invoke(method, packageManager, Integer.valueOf((int) flags), Integer.valueOf(userId));
    }

    static Method usersMethod(Class<?> userManager) throws NoSuchMethodException {
        try {
            // Most releases expose the single-boolean signature.
            return userManager.getMethod("getUsers", boolean.class);
        } catch (NoSuchMethodException missingSingleBoolean) {
            // Some releases use three booleans (excludePartial, excludeDying, excludePreCreated).
            return userManager.getMethod("getUsers", boolean.class, boolean.class, boolean.class);
        }
    }

    static Object users(Method method, Object userManager, boolean excludeDying) throws Throwable {
        if (method.getParameterTypes().length == 1) {
            return invoke(method, userManager, Boolean.valueOf(excludeDying));
        }
        return invoke(method, userManager, Boolean.TRUE, Boolean.valueOf(excludeDying), Boolean.TRUE);
    }

    private static Object invoke(Method method, Object receiver, Object... args) throws Throwable {
        try {
            return method.invoke(receiver, args);
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            throw cause == null ? exception : cause;
        }
    }
}
