package name.modid;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

public class PathGeneratorClient implements ClientModInitializer {
    public static final String MOD_ID = "pathgenerator";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final PathState STATE = new PathState();
    private static final KeyMapping.Category KEY_CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));

    private static KeyMapping toggleKey;
    private static KeyMapping guiKey;
    private static KeyMapping undoKey;

    @Override
    public void onInitializeClient() {
        registerKeybinds();
        registerGoldNuggetEvents();
        registerCommands();
        registerRenderers();
        LOGGER.info("PathGenerator v7 client-side mod initialized for 26.1.2.");
    }

    public static BlockPos resolveTargetBlock(Level level, BlockPos clicked) {
        if (level == null) return clicked.immutable();
        if (!level.getBlockState(clicked).blocksMotion() && level.getBlockState(clicked.below()).blocksMotion()) {
            return clicked.below().immutable();
        }
        return clicked.immutable();
    }

    private void registerKeybinds() {
        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.pathgenerator.toggle",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_G,
                KEY_CATEGORY
        ));

        guiKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.pathgenerator.gui",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_H,
                KEY_CATEGORY
        ));

        undoKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.pathgenerator.undo",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_Z,
                KEY_CATEGORY
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player == null) return;

            while (toggleKey.consumeClick()) {
                STATE.toggleEnabled();
                client.player.sendOverlayMessage(Component.literal(
                        STATE.isEnabled()
                                ? "§b[PathGen] §aMOD AKTIF §7(Tekan H untuk GUI)"
                                : "§b[PathGen] §cMOD NONAKTIF"
                ));
            }

            while (guiKey.consumeClick()) {
                client.setScreen(new PathGeneratorScreen(STATE));
            }

            while (undoKey.consumeClick()) {
                if (STATE.isEnabled() && STATE.undoLastPoint(client.level)) {
                    client.player.sendOverlayMessage(Component.literal(
                            "§b[PathGen] §ePoin terakhir dihapus. Sisa poin: " + STATE.getPoints().size()
                    ));
                }
            }
        });
    }

    private void registerGoldNuggetEvents() {
        // Sneak + Left Click with Gold Nugget -> Set Point 1
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
            if (!level.isClientSide() || !STATE.isEnabled()) return InteractionResult.PASS;
            if (hand == InteractionHand.MAIN_HAND && player.isShiftKeyDown()
                    && player.getMainHandItem().is(Items.GOLD_NUGGET)) {
                BlockPos target = resolveTargetBlock(level, pos);
                STATE.setFirstPoint(target, level);
                player.sendOverlayMessage(Component.literal(
                        "§b[PathGen] §6Poin 1 diset: §f" + target.toShortString()
                ));
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });

        // Sneak + Right Click with Gold Nugget -> Add Point 2, 3, 4...
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (!level.isClientSide() || !STATE.isEnabled()) return InteractionResult.PASS;
            if (hand == InteractionHand.MAIN_HAND && player.isShiftKeyDown()
                    && player.getMainHandItem().is(Items.GOLD_NUGGET)) {
                BlockPos target = resolveTargetBlock(level, hitResult.getBlockPos());
                STATE.addPoint(target, level);
                int count = STATE.getPoints().size();
                int visible = STATE.countVisibleBlocks(level);
                player.sendOverlayMessage(Component.literal(
                        "§b[PathGen] §aPoin " + count + " ditambah: §f"
                                + target.toShortString()
                                + " §7(" + PathState.formatBlocksWithStacks(visible) + ")"
                ));
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });
    }

    private void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommands.literal("pathgen")
                    .then(ClientCommands.literal("gui").executes(ctx -> {
                        Minecraft mc = Minecraft.getInstance();
                        mc.execute(() -> mc.setScreen(new PathGeneratorScreen(STATE)));
                        return 1;
                    }))
                    .then(ClientCommands.literal("toggle").executes(ctx -> {
                        STATE.toggleEnabled();
                        ctx.getSource().sendFeedback(Component.literal(
                                "§b[PathGen] §fStatus: " + (STATE.isEnabled() ? "§aON" : "§cOFF")));
                        return 1;
                    }))
                    .then(ClientCommands.literal("pos").executes(ctx -> {
                        Minecraft mc = Minecraft.getInstance();
                        if (mc.player != null) {
                            BlockPos target = resolveTargetBlock(mc.level, mc.player.blockPosition());
                            if (STATE.getPoints().isEmpty()) {
                                STATE.setFirstPoint(target, mc.level);
                            } else {
                                STATE.addPoint(target, mc.level);
                            }
                            ctx.getSource().sendFeedback(Component.literal(
                                    "§b[PathGen] §fPoin ditambah di " + target.toShortString()
                                            + " (" + STATE.getPoints().size() + " total)."));
                        }
                        return 1;
                    }))
                    .then(ClientCommands.literal("nudge")
                            .then(ClientCommands.argument("dx", IntegerArgumentType.integer(-64, 64))
                                    .then(ClientCommands.argument("dy", IntegerArgumentType.integer(-64, 64))
                                            .then(ClientCommands.argument("dz", IntegerArgumentType.integer(-64, 64))
                                                    .executes(ctx -> {
                                                        Minecraft mc = Minecraft.getInstance();
                                                        int idx = STATE.getPoints().size() - 1;
                                                        int dx = IntegerArgumentType.getInteger(ctx, "dx");
                                                        int dy = IntegerArgumentType.getInteger(ctx, "dy");
                                                        int dz = IntegerArgumentType.getInteger(ctx, "dz");
                                                        if (STATE.nudgePoint(idx, dx, dy, dz, mc.level)) {
                                                            ctx.getSource().sendFeedback(Component.literal(
                                                                    "§b[PathGen] §fPoin terakhir digeser (" + dx + ", " + dy + ", " + dz + ")."));
                                                        } else {
                                                            ctx.getSource().sendFeedback(Component.literal("§cBelum ada poin untuk digeser."));
                                                        }
                                                        return 1;
                                                    })))))
                    .then(ClientCommands.literal("refresh").executes(ctx -> {
                        Minecraft mc = Minecraft.getInstance();
                        STATE.refreshTerrain(mc.level);
                        ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §aKontur tanah dipindai ulang."));
                        return 1;
                    }))
                    .then(ClientCommands.literal("undo").executes(ctx -> {
                        Minecraft mc = Minecraft.getInstance();
                        STATE.undoLastPoint(mc.level);
                        ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §fPoin terakhir dihapus."));
                        return 1;
                    }))
                    .then(ClientCommands.literal("clear").executes(ctx -> {
                        STATE.clearPoints();
                        ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §fHologram dibersihkan."));
                        return 1;
                    }))
                    .then(ClientCommands.literal("mode")
                            .then(ClientCommands.argument("type", StringArgumentType.word()).executes(ctx -> {
                                Minecraft mc = Minecraft.getInstance();
                                ShapeMode m = ShapeMode.fromString(StringArgumentType.getString(ctx, "type"));
                                STATE.setMode(m, mc.level);
                                ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §fMode: " + m.getDisplayName()));
                                return 1;
                            })))
                    .then(ClientCommands.literal("save")
                            .executes(ctx -> {
                                boolean ok = STATE.savePreset("default");
                                ctx.getSource().sendFeedback(Component.literal(ok ? "§aPreset 'default' disimpan." : "§cGagal simpan."));
                                return 1;
                            })
                            .then(ClientCommands.argument("name", StringArgumentType.word()).executes(ctx -> {
                                String n = StringArgumentType.getString(ctx, "name");
                                boolean ok = STATE.savePreset(n);
                                ctx.getSource().sendFeedback(Component.literal(ok ? "§aPreset '" + n + "' disimpan." : "§cGagal simpan."));
                                return 1;
                            })))
                    .then(ClientCommands.literal("load")
                            .executes(ctx -> {
                                Minecraft mc = Minecraft.getInstance();
                                boolean ok = STATE.loadPreset("default", mc.level);
                                ctx.getSource().sendFeedback(Component.literal(ok ? "§aPreset 'default' dimuat." : "§cPreset 'default' belum ada."));
                                return 1;
                            })
                            .then(ClientCommands.argument("name", StringArgumentType.word()).executes(ctx -> {
                                Minecraft mc = Minecraft.getInstance();
                                String n = StringArgumentType.getString(ctx, "name");
                                boolean ok = STATE.loadPreset(n, mc.level);
                                ctx.getSource().sendFeedback(Component.literal(ok ? "§aPreset '" + n + "' dimuat." : "§cPreset '" + n + "' tidak ditemukan."));
                                return 1;
                            })))
                    .then(ClientCommands.literal("delete")
                            .then(ClientCommands.argument("name", StringArgumentType.word()).executes(ctx -> {
                                String n = StringArgumentType.getString(ctx, "name");
                                boolean ok = STATE.deletePreset(n);
                                ctx.getSource().sendFeedback(Component.literal(ok ? "§ePreset '" + n + "' dihapus." : "§cPreset '" + n + "' tidak ditemukan."));
                                return 1;
                            })))
                    .then(ClientCommands.literal("list").executes(ctx -> {
                        List<PathState.PresetInfo> presets = STATE.listPresets();
                        if (presets.isEmpty()) {
                            ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §7Belum ada preset tersimpan."));
                        } else {
                            StringBuilder sb = new StringBuilder("§b[PathGen] §fPreset: ");
                            for (int i = 0; i < presets.size(); i++) {
                                if (i > 0) sb.append("§7, §f");
                                sb.append(presets.get(i).name());
                            }
                            ctx.getSource().sendFeedback(Component.literal(sb.toString()));
                        }
                        return 1;
                    }))
            );
        });
    }

    private void registerRenderers() {
        LevelRenderEvents.END_MAIN.register(context -> HologramRenderer.render(context, STATE));
        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath(MOD_ID, "hud"),
                (graphics, deltaTracker) -> HudOverlay.render(graphics, STATE)
        );
    }
}
