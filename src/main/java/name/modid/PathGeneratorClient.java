package name.modid;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PathGeneratorClient implements ClientModInitializer {
    public static final String MOD_ID = "pathgenerator";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final PathState STATE = new PathState();

    private static KeyMapping toggleKey;
    private static KeyMapping guiKey;
    private static KeyMapping undoKey;

    @Override
    public void onInitializeClient() {
        registerKeybinds();
        registerGoldNuggetEvents();
        registerCommands();
        registerRenderers();
        LOGGER.info("PathGenerator client-side mod initialized.");
    }

    private void registerKeybinds() {
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.pathgenerator.toggle",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_G,
                "category.pathgenerator.keys"
        ));

        guiKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.pathgenerator.gui",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_H,
                "category.pathgenerator.keys"
        ));

        undoKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.pathgenerator.undo",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_Z,
                "category.pathgenerator.keys"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player == null) return;

            while (toggleKey.consumeClick()) {
                STATE.toggleEnabled();
                client.player.displayClientMessage(
                        Component.literal(STATE.isEnabled()
                                ? "§b[PathGen] §aMOD AKTIF §7(Tekan H untuk GUI)"
                                : "§b[PathGen] §cMOD NONAKTIF"),
                        true
                );
            }

            while (guiKey.consumeClick()) {
                client.setScreen(new PathGeneratorScreen(STATE));
            }

            while (undoKey.consumeClick()) {
                if (STATE.isEnabled() && STATE.undoLastPoint(client.level)) {
                    client.player.displayClientMessage(
                            Component.literal("§b[PathGen] §ePoin terakhir dihapus. Sisa poin: " + STATE.getPoints().size()),
                            true
                    );
                }
            }
        });
    }

    private void registerGoldNuggetEvents() {
        // Sneak + Left Click with Gold Nugget -> Set Point 1 (start new path)
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
            if (!level.isClientSide() || !STATE.isEnabled()) return InteractionResult.PASS;
            if (hand == InteractionHand.MAIN_HAND && player.isShiftKeyDown()
                    && player.getMainHandItem().is(Items.GOLD_NUGGET)) {
                STATE.setFirstPoint(pos, level);
                player.displayClientMessage(
                        Component.literal("§b[PathGen] §6Poin 1 diset: §f" + pos.toShortString()),
                        true
                );
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });

        // Sneak + Right Click with Gold Nugget -> Add Point 2, 3, 4...
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (!level.isClientSide() || !STATE.isEnabled()) return InteractionResult.PASS;
            if (hand == InteractionHand.MAIN_HAND && player.isShiftKeyDown()
                    && player.getMainHandItem().is(Items.GOLD_NUGGET)) {
                STATE.addPoint(hitResult.getBlockPos(), level);
                int count = STATE.getPoints().size();
                player.displayClientMessage(
                        Component.literal("§b[PathGen] §aPoin " + count + " ditambah: §f"
                                + hitResult.getBlockPos().toShortString()
                                + " §7(" + STATE.getCachedBlocks().size() + " blok)"),
                        true
                );
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });
    }

    private void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommandManager.literal("pathgen")
                    .then(ClientCommandManager.literal("gui").executes(ctx -> {
                        Minecraft mc = Minecraft.getInstance();
                        mc.execute(() -> mc.setScreen(new PathGeneratorScreen(STATE)));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("toggle").executes(ctx -> {
                        STATE.toggleEnabled();
                        ctx.getSource().sendFeedback(Component.literal(
                                "§b[PathGen] §fStatus: " + (STATE.isEnabled() ? "§aON" : "§cOFF")));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("pos").executes(ctx -> {
                        Minecraft mc = Minecraft.getInstance();
                        if (mc.player != null) {
                            if (STATE.getPoints().isEmpty()) {
                                STATE.setFirstPoint(mc.player.blockPosition(), mc.level);
                            } else {
                                STATE.addPoint(mc.player.blockPosition(), mc.level);
                            }
                            ctx.getSource().sendFeedback(Component.literal(
                                    "§b[PathGen] §fPoin ditambah (" + STATE.getPoints().size() + " total)."));
                        }
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("undo").executes(ctx -> {
                        Minecraft mc = Minecraft.getInstance();
                        STATE.undoLastPoint(mc.level);
                        ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §fPoin terakhir dihapus."));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("clear").executes(ctx -> {
                        STATE.clearPoints();
                        ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §fHologram dibersihkan."));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("mode")
                            .then(ClientCommandManager.argument("type", StringArgumentType.word()).executes(ctx -> {
                                Minecraft mc = Minecraft.getInstance();
                                ShapeMode m = ShapeMode.fromString(StringArgumentType.getString(ctx, "type"));
                                STATE.setMode(m, mc.level);
                                ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §fMode: " + m.getDisplayName()));
                                return 1;
                            })))
                    .then(ClientCommandManager.literal("save").executes(ctx -> {
                        boolean ok = STATE.savePreset();
                        ctx.getSource().sendFeedback(Component.literal(ok ? "§aPreset disimpan." : "§cGagal simpan."));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("load").executes(ctx -> {
                        Minecraft mc = Minecraft.getInstance();
                        boolean ok = STATE.loadPreset(mc.level);
                        ctx.getSource().sendFeedback(Component.literal(ok ? "§aPreset dimuat." : "§cPreset belum ada."));
                        return 1;
                    }))
            );
        });
    }

    private void registerRenderers() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(context -> HologramRenderer.render(context, STATE));
        HudRenderCallback.EVENT.register((graphics, tickCounter) -> HudOverlay.render(graphics, STATE));
    }
}
