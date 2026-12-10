package com.terraformersmc.modmenu.api;

/**
 * Compile-only stub matching Mod Menu's official ModMenuApi interface.
 * Excluded from the built JAR by build.gradle; resolved against Mod Menu at runtime if installed.
 */
public interface ModMenuApi {
    default ConfigScreenFactory<?> getModConfigScreenFactory() {
        return screen -> null;
    }
}
