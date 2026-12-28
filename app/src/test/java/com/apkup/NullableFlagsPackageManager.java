package com.apkup;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

/**
 * Pure-JVM test bridge for API 33+ {@link PackageManager} overloads that take
 * {@link PackageManager.PackageInfoFlags}.
 *
 * <p>Under {@code unitTests.isReturnDefaultValues = true}, {@code PackageInfoFlags.of(long)}
 * returns {@code null} on the JVM. Overriding {@code @NonNull PackageInfoFlags} directly in
 * Kotlin injects {@code Intrinsics.checkNotNullParameter}, which throws NPE before reaching
 * the fake body. Delegating through Java avoids Kotlin's synthetic null check while keeping
 * production code completely untouched.
 */
abstract class NullableFlagsPackageManager extends PackageManager {

    @Override
    public PackageInfo getPackageInfo(String packageName, PackageInfoFlags flags)
            throws NameNotFoundException {
        return onGetPackageInfoWithFlags(packageName, flags);
    }

    @Override
    public PackageInfo getPackageArchiveInfo(String archiveFilePath, PackageInfoFlags flags) {
        return onGetPackageArchiveInfoWithFlags(archiveFilePath, flags);
    }

    protected abstract PackageInfo onGetPackageInfoWithFlags(
            String packageName, PackageInfoFlags flags) throws NameNotFoundException;

    protected abstract PackageInfo onGetPackageArchiveInfoWithFlags(
            String archiveFilePath, PackageInfoFlags flags);
}
