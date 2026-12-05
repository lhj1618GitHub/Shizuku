package moe.shizuku.common.util;

import android.content.pm.IPackageManager;
import android.content.pm.PackageInfo;
import android.content.pm.UserInfo;
import android.os.Build;
import android.os.IUserManager;
import android.util.ArraySet;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import rikka.hidden.compat.util.SystemServiceBinder;

/**
 * Compatibility helpers for enumerating installed packages and users.
 *
 * <p>Android 17 (API 37) changed the return type of
 * {@code IPackageManager.getInstalledPackages(long, int)} from {@code ParceledListSlice} to
 * {@code android.content.pm.PackageInfoList}. Since a JVM method descriptor includes the return
 * type, the precompiled hidden-compat call throws {@code NoSuchMethodError} on Android 17; its
 * "NoThrow" wrapper swallows the error and returns an empty list. As a result the manager shows an
 * empty "authorized applications" list and the server never pushes its binder to clients.
 *
 * <p>Here the platform method is resolved reflectively by name + parameter types (never by return
 * type) and the result is read through a {@code getList()} call, which both the old
 * {@code ParceledListSlice} and the new {@code PackageInfoList} expose. User enumeration is handled
 * the same way because the {@code IUserManager.getUsers} overload also differs across releases.
 */
public final class DiscoveryCompat {

    public static final String TAG = "ShizukuDiscovery";

    // SystemServiceBinder applies the manager's ShizukuBinderWrapper listener when present.
    private static final SystemServiceBinder<IPackageManager> PACKAGE_MANAGER =
            new SystemServiceBinder<>("package", IPackageManager.Stub::asInterface);
    private static final SystemServiceBinder<IUserManager> USER_MANAGER =
            new SystemServiceBinder<>("user", IUserManager.Stub::asInterface);

    private DiscoveryCompat() {
    }

    @SuppressWarnings("unchecked")
    public static List<PackageInfo> getInstalledPackages(long flags, int userId) throws Throwable {
        IPackageManager packageManager = PACKAGE_MANAGER.get();
        if (packageManager == null) {
            throw new IllegalStateException("Package manager service is unavailable");
        }
        Method method = PlatformApiReflection.installedPackagesMethod(
                IPackageManager.class, Build.VERSION.SDK_INT >= 33);
        Object result = PlatformApiReflection.installedPackages(method, packageManager, flags, userId);
        if (result == null) {
            throw new IllegalStateException("getInstalledPackages returned null");
        }
        // Both ParceledListSlice and Android 17's PackageInfoList expose getList(). Resolving it
        // reflectively avoids referencing a return type that does not exist on older platforms.
        Method getList = result.getClass().getMethod("getList");
        Object list = getList.invoke(result);
        if (!(list instanceof List)) {
            throw new IllegalStateException("getInstalledPackages returned an unexpected list: "
                    + (list == null ? "null" : list.getClass().getName()));
        }
        return (List<PackageInfo>) list;
    }

    /** Best-effort variant that never throws; keeps hidden-compat's previous behavior. */
    public static List<PackageInfo> getInstalledPackagesNoThrow(long flags, int userId) {
        try {
            return getInstalledPackages(flags, userId);
        } catch (Throwable failure) {
            Log.w(TAG, "getInstalledPackages failed userId=" + userId + " flags=0x"
                    + Long.toHexString(flags), failure);
            return Collections.emptyList();
        }
    }

    @SuppressWarnings("unchecked")
    public static List<UserInfo> getUsers(boolean excludeDying) throws Throwable {
        IUserManager userManager = USER_MANAGER.get();
        if (userManager == null) {
            throw new IllegalStateException("User manager service is unavailable");
        }
        Method method = PlatformApiReflection.usersMethod(IUserManager.class);
        Object value = PlatformApiReflection.users(method, userManager, excludeDying);
        if (!(value instanceof List)) {
            throw new IllegalStateException("getUsers returned "
                    + (value == null ? "null" : value.getClass().getName()));
        }
        return (List<UserInfo>) value;
    }

    /** Preserve hidden-compat's fallback to user 0 only when enumeration fails. */
    public static Collection<Integer> getUserIdsNoThrow() {
        Set<Integer> result = new ArraySet<>();
        try {
            for (UserInfo user : getUsers(true)) {
                result.add(user.id);
            }
        } catch (Throwable failure) {
            Log.w(TAG, "getUsers failed; adding fallback userId=0", failure);
            result.add(0);
        }
        return result;
    }
}
