package com.example.app.common.transaction;

import org.jmolecules.architecture.onion.simplified.ApplicationRing;
import org.jspecify.annotations.Nullable;
import org.jmolecules.architecture.onion.simplified.DomainRing;
import org.jmolecules.architecture.onion.simplified.InfrastructureRing;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds the onion ring of a class from the {@code package-info} of its package or, failing that, of the nearest
 * parent package that declares one, as the jMolecules architecture rules do.
 */
final class Rings {

    private static final Map<String, Boolean> APPLICATION_RING_PACKAGES = new ConcurrentHashMap<>();

    private Rings() {
    }

    static boolean inApplicationRing(Class<?> type) {
        return APPLICATION_RING_PACKAGES.computeIfAbsent(type.getPackageName(),
                name -> isApplicationRing(name, type.getClassLoader()));
    }

    private static boolean isApplicationRing(String packageName, @Nullable ClassLoader classLoader) {
        for (var name = packageName; !name.isEmpty(); name = parentOf(name)) {
            var packageInfo = packageInfo(name, classLoader);
            if (packageInfo == null) {
                continue;
            }
            if (packageInfo.isAnnotationPresent(ApplicationRing.class)) {
                return true;
            }
            if (packageInfo.isAnnotationPresent(DomainRing.class)
                    || packageInfo.isAnnotationPresent(InfrastructureRing.class)) {
                return false;
            }
        }
        return false;
    }

    private static @Nullable Class<?> packageInfo(String packageName, @Nullable ClassLoader classLoader) {
        try {
            return Class.forName(packageName + ".package-info", false, classLoader);
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    private static String parentOf(String packageName) {
        var dot = packageName.lastIndexOf('.');
        return dot < 0 ? "" : packageName.substring(0, dot);
    }
}
