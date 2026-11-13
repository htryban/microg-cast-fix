package com.trydent.microgcastfix;

import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.libxposed.api.XposedModule;

/**
 * Fixes microG's "keeps stopping" crash during Cast discovery (libxposed API 101+).
 *
 * org.microg.gms.cast.CastMediaRouteProvider keeps the discovered devices in two plain HashMaps
 * (castDevices, serviceCastIds). NsdManager's resolve/lost callbacks write to them on a background
 * thread, while publishRoutes() iterates castDevices on the main thread. When a Cast device appears
 * or disappears during that iteration, the app dies with a ConcurrentModificationException.
 *
 * The module swaps both maps for ConcurrentHashMaps right after the provider is constructed.
 * Their iterators never throw, and every use in the class (get, containsKey, put, remove, values)
 * behaves the same. Keys and values are never null there (a missing DNS-SD attribute is caught
 * before the put).
 */
public class MainHook extends XposedModule {
    private static final String TAG = "MicrogCastFix";
    private static final String PROVIDER = "org.microg.gms.cast.CastMediaRouteProvider";
    private static final String SERVICE = "com.google.android.gms.cast.media.CastMediaRouteProviderService";
    private static final String[] MAPS = {"castDevices", "serviceCastIds"};

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!param.isFirstPackage()) return;
        Class<?> provider;
        try {
            provider = Class.forName(PROVIDER, false, param.getClassLoader());
        } catch (ClassNotFoundException e) {
            log(Log.WARN, TAG, PROVIDER + " not found; nothing to fix");
            return;
        }
        Field[] fields = new Field[MAPS.length];
        try {
            for (int i = 0; i < MAPS.length; i++) {
                fields[i] = provider.getDeclaredField(MAPS[i]);
                fields[i].setAccessible(true);
            }
        } catch (NoSuchFieldException e) {
            log(Log.ERROR, TAG, "field missing in " + PROVIDER, e);
            return;
        }
        int hooks = 0;
        // The constructor is small enough for dex2oat to inline into its caller, which bypasses a
        // constructor hook. So also hook the service's factory method (and deoptimize it so the
        // constructor call inside it is a real call) and patch the provider it returns.
        for (Constructor<?> ctor : provider.getDeclaredConstructors()) {
            hook(ctor).intercept(chain -> {
                Object result = chain.proceed();
                makeThreadSafe(chain.getThisObject(), fields);
                return result;
            });
            hooks++;
        }
        try {
            Method factory = Class.forName(SERVICE, false, param.getClassLoader())
                    .getDeclaredMethod("onCreateMediaRouteProvider");
            deoptimize(factory);
            hook(factory).intercept(chain -> {
                Object created = chain.proceed();
                if (provider.isInstance(created)) makeThreadSafe(created, fields);
                return created;
            });
            hooks++;
        } catch (ReflectiveOperationException e) {
            log(Log.WARN, TAG, SERVICE + ".onCreateMediaRouteProvider not found", e);
        }
        log(Log.INFO, TAG, "hooked " + PROVIDER + " in " + param.getPackageName() + " (" + hooks + " hooks)");
    }

    private void makeThreadSafe(Object provider, Field[] fields) throws IllegalAccessException {
        boolean changed = false;
        for (Field f : fields) {
            Map<?, ?> old = (Map<?, ?>) f.get(provider);
            if (old != null && !(old instanceof ConcurrentHashMap)) {
                f.set(provider, new ConcurrentHashMap<>(old));
                changed = true;
            }
        }
        if (changed) log(Log.INFO, TAG, "made Cast device maps thread-safe");
    }
}
