package com.terraformersmc.modmenu.api;

import net.minecraft.client.gui.screens.Screen;

/**
 * Compile-only stub matching Mod Menu's official ConfigScreenFactory interface.
 * Excluded from the built JAR by build.gradle; resolved against Mod Menu at runtime if installed.
 */
@FunctionalInterface
public interface ConfigScreenFactory<S extends Screen> {
    S create(Screen parent);
}
