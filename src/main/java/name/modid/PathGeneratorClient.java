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
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;

public class PathGeneratorClient implements ClientModInitializer {
    public static final String MOD_ID = "pathgenerator";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final int GLFW_KEY_PAGE_UP = 266;
    private static final int GLFW_KEY_PAGE_DOWN = 267;

    private static final PathState STATE = new PathState();
    private static final KeyMapping.Category KEY_CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));

    private static KeyMapping toggleKey;
    private static KeyMapping guiKey;
    private static KeyMapping undoKey;
    private static KeyMapping layerUpKey;
    private static KeyMapping layerDownKey;

    private static Level lastLevel = null;
    private static int pendingGuiTicks = 0;
    private static double scrollAccumulator = 0.0;
    private static long lastScrollTimeMs = 0L;

    public static PathState getState() {
        return STATE;
    }

    @Override
    public void onInitializeClient() {
        STATE.loadGlobalSettings();
        registerKeybinds();
        registerGoldNuggetEvents();
        registerCommands();
        registerRenderers();
        LOGGER.info("PathGenerator v7.15 client-side mod initialized for 26.1.2.");
    }

    public static BlockPos resolveTargetBlock(Level level, BlockPos clicked) {
        if (level == null) return clicked.immutable();
        if (!level.isOutsideBuildHeight(clicked) && !level.getBlockState(clicked).blocksMotion()) {
            BlockPos below1 = clicked.below();
            if (!level.isOutsideBuildHeight(below1) && level.getBlockState(below1).blocksMotion()) {
                return below1.immutable();
            }
            BlockPos below2 = below1.below();
            if (!level.isOutsideBuildHeight(below2) && level.getBlockState(below2).blocksMotion()) {
                return below2.immutable();
            }
        }
        return clicked.immutable();
    }

    /**
     * Handles Sneak + Mouse Scroll while holding a Gold Nugget to nudge the currently selected point
     * along the player's look axis (X, Y, or Z). Returns true when scroll should be consumed.
     */
    public static boolean handleSneakScroll(Minecraft client, double vertical) {
        if (client == null || client.screen != null || client.player == null || client.level == null) {
            return false;
        }
        if (!STATE.isEnabled() || STATE.getPoints().isEmpty()) {
            return false;
        }
        if (!client.player.isShiftKeyDown() || !client.player.getMainHandItem().is(Items.GOLD_NUGGET)) {
            return false;
        }

        long now = System.currentTimeMillis();
        if (now - lastScrollTimeMs > 250L || (scrollAccumulator != 0.0 && Math.signum(vertical) != Math.signum(scrollAccumulator))) {
            scrollAccumulator = 0.0;
        }
        lastScrollTimeMs = now;
        scrollAccumulator += vertical;

        if (Math.abs(scrollAccumulator) < 1.0) {
            return true;
        }

        int step = scrollAccumulator > 0.0 ? 1 : -1;
        scrollAccumulator -= step;
        if (Math.abs(scrollAccumulator) > 1.0) {
            scrollAccumulator = 0.0;
        }

        Vec3 look = client.player.getLookAngle();
        double ax = Math.abs(look.x);
        double ay = Math.abs(look.y);
        double az = Math.abs(look.z);

        int dx = 0, dy = 0, dz = 0;
        String axisText;
        if (ay >= ax && ay >= az) {
            dy = look.y >= 0.0 ? step : -step;
            axisText = dy > 0 ? "Y +1" : "Y -1";
        } else if (ax >= az) {
            dx = look.x >= 0.0 ? step : -step;
            axisText = dx > 0 ? "X +1" : "X -1";
        } else {
            dz = look.z >= 0.0 ? step : -step;
            axisText = dz > 0 ? "Z +1" : "Z -1";
        }

        String extra = (dy != 0 && STATE.isFollowTerrain() && STATE.getMode() != ShapeMode.ARCH)
                ? " §e(Ikuti Tanah ON)"
                : "";
        int dropped = STATE.getHiddenPointCount();
        String dropNote = dropped > 0 ? (" §e(-" + dropped + " poin ekstra)") : "";
        if (STATE.isNudgeAllMode()) {
            if (STATE.nudgeAllPoints(dx, dy, dz, client.level)) {
                client.player.sendOverlayMessage(Component.literal(
                        String.format("§b[PathGen] §eSemua (%d poin) §fdigeser §e%s §7(Auto-Hide reset)%s%s",
                                STATE.getActivePointCount(), axisText, dropNote, extra)
                ));
            }
        } else {
            int idx = STATE.getSelectedPointIndex();
            if (idx < 0) {
                return false;
            }
            if (STATE.nudgePoint(idx, dx, dy, dz, client.level)) {
                BlockPos updated = STATE.getPoints().get(idx);
                client.player.sendOverlayMessage(Component.literal(
                        String.format("§b[PathGen] §fPoin %d/%d digeser §e%s §7(%s)%s%s",
                                idx + 1, STATE.getActivePointCount(), axisText, updated.toShortString(), dropNote, extra)
                ));
            }
        }
        return true;
    }

    private record AimTarget(BlockPos pos, boolean isAirFallback) {}

    private static int snapGrid(int value, int grid) {
        return Math.floorDiv(value + (grid / 2), grid) * grid;
    }

    private static AimTarget resolvePreviewTarget(Minecraft mc, BlockPos crosshairPos) {
        if (!STATE.isEnabled() || !STATE.isLivePreview() || mc.player == null || mc.level == null) {
            return null;
        }
        if (!mc.player.getMainHandItem().is(Items.GOLD_NUGGET)) {
            return null;
        }
        int ptCount = STATE.getActivePointCount();
        if (ptCount == 0) {
            // Before Point 1 is set, show remote landing box while flying + holding Sneak
            if (crosshairPos == null && mc.player.isShiftKeyDown()) {
                return raycastAimTarget(mc, mc.level);
            }
            return null;
        }
        if (ptCount >= 2) {
            if (!STATE.getMode().supportsMultiPoint() || !mc.player.isShiftKeyDown()) {
                return null;
            }
        }
        if (crosshairPos != null) {
            return new AimTarget(resolveTargetBlock(mc.level, crosshairPos), false);
        }
        return raycastAimTarget(mc, mc.level);
    }

    /**
     * Resolves the remote target when the player is flying or aiming beyond vanilla block reach (~4.5 blocks).
     * Shared by BOTH Live Preview and remote Sneak+Click placement so clicks ALWAYS land where preview shows:
     * 1. Exact 3D DDA voxel raycast up to renderDistance (1-block precision on solid terrain).
     * 2. Grid-snapped horizontal plane intersection at active build elevation (refY) over void/unloaded edge.
     * 3. Grid-snapped mid-air gaze projection (2-block near, 4-block >32 blocks) to prevent camera-jitter lag.
     */
    private static AimTarget raycastAimTarget(Minecraft mc, Level level) {
        Vec3 start = mc.gameRenderer.getMainCamera().position();
        Vec3 look = mc.player.getLookAngle();
        double len = Math.sqrt(look.x * look.x + look.y * look.y + look.z * look.z);
        if (len < 1e-6) {
            return null;
        }
        double dx = look.x / len;
        double dy = look.y / len;
        double dz = look.z / len;

        double maxDist = STATE.getRenderDistance();
        boolean ignoreLeaves = STATE.isFollowTerrain();

        int vx = (int) Math.floor(start.x);
        int vy = (int) Math.floor(start.y);
        int vz = (int) Math.floor(start.z);

        int stepX = dx > 0.0 ? 1 : (dx < 0.0 ? -1 : 0);
        int stepY = dy > 0.0 ? 1 : (dy < 0.0 ? -1 : 0);
        int stepZ = dz > 0.0 ? 1 : (dz < 0.0 ? -1 : 0);

        double tDeltaX = stepX != 0 ? Math.abs(1.0 / dx) : Double.POSITIVE_INFINITY;
        double tDeltaY = stepY != 0 ? Math.abs(1.0 / dy) : Double.POSITIVE_INFINITY;
        double tDeltaZ = stepZ != 0 ? Math.abs(1.0 / dz) : Double.POSITIVE_INFINITY;

        double tMaxX = stepX > 0 ? ((vx + 1.0 - start.x) * tDeltaX)
                : (stepX < 0 ? ((start.x - vx) * tDeltaX) : Double.POSITIVE_INFINITY);
        double tMaxY = stepY > 0 ? ((vy + 1.0 - start.y) * tDeltaY)
                : (stepY < 0 ? ((start.y - vy) * tDeltaY) : Double.POSITIVE_INFINITY);
        double tMaxZ = stepZ > 0 ? ((vz + 1.0 - start.z) * tDeltaZ)
                : (stepZ < 0 ? ((start.z - vz) * tDeltaZ) : Double.POSITIVE_INFINITY);

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int maxSteps = (int) (maxDist * 3.0) + 16;
        double t = 0.0;

        for (int step = 0; step < maxSteps; step++) {
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                t = tMaxX;
                tMaxX += tDeltaX;
                vx += stepX;
            } else if (tMaxY <= tMaxZ) {
                t = tMaxY;
                tMaxY += tDeltaY;
                vy += stepY;
            } else {
                t = tMaxZ;
                tMaxZ += tDeltaZ;
                vz += stepZ;
            }

            if (t > maxDist) {
                break;
            }

            if (level.isOutsideBuildHeight(vy)) {
                if ((vy > 0 && stepY >= 0) || (vy < 0 && stepY <= 0)) {
                    break;
                }
                continue;
            }

            cursor.set(vx, vy, vz);
            if (!level.isLoaded(cursor)) {
                break;
            }

            BlockState bs = level.getBlockState(cursor);
            if (bs.blocksMotion() && !(ignoreLeaves && bs.is(BlockTags.LEAVES))) {
                return new AimTarget(cursor.immutable(), false);
            }
        }

        // Fallback when ray hits no solid block (sky, void, unloaded edge, or very high flight)
        List<BlockPos> activePts = STATE.getActivePoints();
        int refY = activePts.isEmpty()
                ? mc.player.blockPosition().getY()
                : activePts.get(activePts.size() - 1).getY();

        // Fallback 1: Grid-snapped horizontal plane intersection at active build elevation (y = refY + 0.5)
        if (Math.abs(dy) > 0.02) {
            double tPlane = (refY + 0.5 - start.y) / dy;
            if (tPlane > 1.0 && tPlane <= maxDist) {
                int grid = tPlane > 32.0 ? 4 : 2;
                int px = snapGrid((int) Math.floor(start.x + dx * tPlane), grid);
                int pz = snapGrid((int) Math.floor(start.z + dz * tPlane), grid);
                int py = level.isOutsideBuildHeight(refY) ? 64 : refY;
                return new AimTarget(new BlockPos(px, py, pz), true);
            }
        }

        // Fallback 2: Grid-snapped mid-air gaze projection
        double airDist = Math.min(48.0, Math.max(16.0, Math.abs(start.y - refY) + 12.0));
        airDist = Math.min(airDist, maxDist);
        int grid = airDist > 32.0 ? 4 : 2;
        int px = snapGrid((int) Math.floor(start.x + dx * airDist), grid);
        int py = snapGrid((int) Math.floor(start.y + dy * airDist), grid);
        int pz = snapGrid((int) Math.floor(start.z + dz * airDist), grid);
        if (level.isOutsideBuildHeight(py)) {
            py = level.isOutsideBuildHeight(refY) ? 64 : refY;
        }
        return new AimTarget(new BlockPos(px, py, pz), true);
    }

    private static String resolveWorldDimKey(Minecraft client) {
        if (client.level == null) return null;
        String worldId;
        if (client.getSingleplayerServer() != null) {
            String folderName = null;
            try {
                Path worldRoot = client.getSingleplayerServer().getWorldPath(LevelResource.ROOT)
                        .toAbsolutePath().normalize();
                if (worldRoot.getFileName() != null) {
                    folderName = worldRoot.getFileName().toString();
                }
            } catch (RuntimeException ignored) {}
            if (folderName == null || folderName.isBlank()) {
                folderName = client.getSingleplayerServer().getWorldData().getLevelName();
            }
            worldId = "sp_" + folderName;
        } else if (client.getCurrentServer() != null && client.getCurrentServer().ip != null) {
            worldId = "mp_" + client.getCurrentServer().ip;
        } else {
            worldId = "local";
        }

        String dimRaw = client.level.dimension().toString();
        int slash = dimRaw.lastIndexOf('/');
        int close = dimRaw.lastIndexOf(']');
        String dimId = (slash >= 0 && close > slash)
                ? dimRaw.substring(slash + 1, close).trim()
                : dimRaw;
        return worldId + "__" + dimId;
    }

    private void registerKeybinds() {
        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.pathgenerator.toggle",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_J,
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

        layerUpKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.pathgenerator.layer_up",
                InputConstants.Type.KEYSYM,
                GLFW_KEY_PAGE_UP,
                KEY_CATEGORY
        ));

        layerDownKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.pathgenerator.layer_down",
                InputConstants.Type.KEYSYM,
                GLFW_KEY_PAGE_DOWN,
                KEY_CATEGORY
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level != lastLevel) {
                lastLevel = client.level;
                pendingGuiTicks = 0;
                scrollAccumulator = 0.0;
                STATE.onWorldOrDimensionChanged(resolveWorldDimKey(client), client.level);
            }

            if (client.player == null || client.level == null) return;

            if (pendingGuiTicks > 0) {
                pendingGuiTicks--;
                if (pendingGuiTicks == 0) {
                    client.setScreen(new PathGeneratorScreen(STATE));
                }
            }

            BlockPos crosshairPos = null;
            HitResult hit = client.hitResult;
            if (hit instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
                crosshairPos = bhr.getBlockPos();
            }
            STATE.tick(client.level, crosshairPos);
            AimTarget previewAim = resolvePreviewTarget(client, crosshairPos);
            STATE.updatePreviewOnTick(
                    previewAim != null ? previewAim.pos() : null,
                    previewAim != null && previewAim.isAirFallback(),
                    client.level
            );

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
                if (STATE.isEnabled()) {
                    String undone = STATE.undoLastAction(client.level);
                    if (undone != null) {
                        client.player.sendOverlayMessage(Component.literal(
                                "§b[PathGen] §eUndo: §f" + undone + " §7(sisa riwayat: " + STATE.getUndoCount() + ")"
                        ));
                    } else {
                        client.player.sendOverlayMessage(Component.literal("§b[PathGen] §7Tidak ada aksi untuk di-Undo."));
                    }
                }
            }

            while (layerUpKey.consumeClick()) {
                if (STATE.isEnabled()) {
                    STATE.stepLayerY(1);
                    client.player.sendOverlayMessage(Component.literal(
                            "§b[PathGen] §eLayer Y: §f" + STATE.getActiveLayerY()
                                    + " §7(" + STATE.getLayerMode().getDisplayName() + ")"
                    ));
                }
            }

            while (layerDownKey.consumeClick()) {
                if (STATE.isEnabled()) {
                    STATE.stepLayerY(-1);
                    client.player.sendOverlayMessage(Component.literal(
                            "§b[PathGen] §eLayer Y: §f" + STATE.getActiveLayerY()
                                    + " §7(" + STATE.getLayerMode().getDisplayName() + ")"
                    ));
                }
            }
        });
    }

    private void registerGoldNuggetEvents() {
        // Remote Sneak + Left/Right Click when aiming beyond vanilla reach (flying / mid-air)
        // Consumes clicks before handleKeybinds() so clicks place at the EXACT Live Preview target
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (client.screen != null || client.player == null || client.level == null) return;
            if (!STATE.isEnabled() || !client.player.isShiftKeyDown()) return;
            if (!client.player.getMainHandItem().is(Items.GOLD_NUGGET)) return;

            HitResult hit = client.hitResult;
            if (hit != null && hit.getType() != HitResult.Type.MISS) {
                return;
            }

            if (client.options.keyAttack.consumeClick()) {
                while (client.options.keyAttack.consumeClick()) {}
                AimTarget aim = raycastAimTarget(client, client.level);
                if (aim != null) {
                    STATE.setFirstPoint(aim.pos(), client.level);
                    client.player.sendOverlayMessage(Component.literal(
                            "§b[PathGen] §6Poin 1 diset (jarak jauh): §f" + aim.pos().toShortString()
                    ));
                }
            }

            if (client.options.keyUse.consumeClick()) {
                while (client.options.keyUse.consumeClick()) {}
                AimTarget aim = raycastAimTarget(client, client.level);
                if (aim != null) {
                    int dropped = STATE.getHiddenPointCount();
                    STATE.addPoint(aim.pos(), client.level);
                    int count = STATE.getActivePointCount();
                    int visible = STATE.getCachedVisibleCount();
                    String dropNote = dropped > 0 ? (" §e(-" + dropped + " poin ekstra, Z=Undo)") : "";
                    client.player.sendOverlayMessage(Component.literal(
                            "§b[PathGen] §aPoin " + count + " ditambah (jarak jauh): §f"
                                    + aim.pos().toShortString()
                                    + " §7(" + PathState.formatBlocksWithStacks(visible) + ")" + dropNote
                    ));
                }
            }
        });

        // Sneak + Left Click with Gold Nugget (within vanilla block reach) -> Set Point 1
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
            STATE.notifyInteractionNear(pos);
            return InteractionResult.PASS;
        });

        // Sneak + Right Click with Gold Nugget -> Add Point 2, 3, 4...
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (!level.isClientSide() || !STATE.isEnabled()) return InteractionResult.PASS;
            BlockPos clicked = hitResult.getBlockPos();
            if (hand == InteractionHand.MAIN_HAND && player.isShiftKeyDown()
                    && player.getMainHandItem().is(Items.GOLD_NUGGET)) {
                int dropped = STATE.getHiddenPointCount();
                BlockPos target = resolveTargetBlock(level, clicked);
                STATE.addPoint(target, level);
                int count = STATE.getActivePointCount();
                int visible = STATE.getCachedVisibleCount();
                String dropNote = dropped > 0 ? (" §e(-" + dropped + " poin ekstra, Z=Undo)") : "";
                player.sendOverlayMessage(Component.literal(
                        "§b[PathGen] §aPoin " + count + " ditambah: §f"
                                + target.toShortString()
                                + " §7(" + PathState.formatBlocksWithStacks(visible) + ")" + dropNote
                ));
                return InteractionResult.FAIL;
            }
            STATE.notifyInteractionNear(clicked);
            STATE.notifyInteractionNear(clicked.relative(hitResult.getDirection()));
            return InteractionResult.PASS;
        });
    }

    private void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommands.literal("pathgen")
                    .then(ClientCommands.literal("gui").executes(ctx -> {
                        pendingGuiTicks = 2;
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
                                            + " (" + STATE.getActivePointCount() + " total)."));
                        }
                        return 1;
                    }))
                    .then(ClientCommands.literal("layer")
                            .then(ClientCommands.literal("all").executes(ctx -> {
                                STATE.setLayerMode(PathState.LayerMode.ALL);
                                ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §fLayer: §aSemua"));
                                return 1;
                            }))
                            .then(ClientCommands.literal("single")
                                    .executes(ctx -> {
                                        STATE.setLayerMode(PathState.LayerMode.SINGLE);
                                        ctx.getSource().sendFeedback(Component.literal(
                                                "§b[PathGen] §fLayer: §e1 Layer Y (" + STATE.getActiveLayerY() + ")"));
                                        return 1;
                                    })
                                    .then(ClientCommands.argument("y", IntegerArgumentType.integer(-64, 320)).executes(ctx -> {
                                        int y = IntegerArgumentType.getInteger(ctx, "y");
                                        STATE.setLayerMode(PathState.LayerMode.SINGLE);
                                        STATE.setActiveLayerY(y);
                                        ctx.getSource().sendFeedback(Component.literal(
                                                "§b[PathGen] §fLayer: §e1 Layer Y (" + y + ")"));
                                        return 1;
                                    })))
                            .then(ClientCommands.literal("below")
                                    .executes(ctx -> {
                                        STATE.setLayerMode(PathState.LayerMode.BELOW_EQUAL);
                                        ctx.getSource().sendFeedback(Component.literal(
                                                "§b[PathGen] §fLayer: §b<= Layer Y (" + STATE.getActiveLayerY() + ")"));
                                        return 1;
                                    })
                                    .then(ClientCommands.argument("y", IntegerArgumentType.integer(-64, 320)).executes(ctx -> {
                                        int y = IntegerArgumentType.getInteger(ctx, "y");
                                        STATE.setLayerMode(PathState.LayerMode.BELOW_EQUAL);
                                        STATE.setActiveLayerY(y);
                                        ctx.getSource().sendFeedback(Component.literal(
                                                "§b[PathGen] §fLayer: §b<= Layer Y (" + y + ")"));
                                        return 1;
                                    })))
                            .then(ClientCommands.literal("up").executes(ctx -> {
                                STATE.stepLayerY(1);
                                ctx.getSource().sendFeedback(Component.literal(
                                        "§b[PathGen] §fLayer Y: §e" + STATE.getActiveLayerY()));
                                return 1;
                            }))
                            .then(ClientCommands.literal("down").executes(ctx -> {
                                STATE.stepLayerY(-1);
                                ctx.getSource().sendFeedback(Component.literal(
                                        "§b[PathGen] §fLayer Y: §e" + STATE.getActiveLayerY()));
                                return 1;
                            })))
                    .then(ClientCommands.literal("nudge")
                            .then(ClientCommands.argument("dx", IntegerArgumentType.integer(-64, 64))
                                    .then(ClientCommands.argument("dy", IntegerArgumentType.integer(-64, 64))
                                            .then(ClientCommands.argument("dz", IntegerArgumentType.integer(-64, 64))
                                                    .executes(ctx -> {
                                                        Minecraft mc = Minecraft.getInstance();
                                                        int idx = STATE.getSelectedPointIndex();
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
                    .then(ClientCommands.literal("move")
                            .then(ClientCommands.argument("dx", IntegerArgumentType.integer(-256, 256))
                                    .then(ClientCommands.argument("dy", IntegerArgumentType.integer(-256, 256))
                                            .then(ClientCommands.argument("dz", IntegerArgumentType.integer(-256, 256))
                                                    .executes(ctx -> {
                                                        Minecraft mc = Minecraft.getInstance();
                                                        int dx = IntegerArgumentType.getInteger(ctx, "dx");
                                                        int dy = IntegerArgumentType.getInteger(ctx, "dy");
                                                        int dz = IntegerArgumentType.getInteger(ctx, "dz");
                                                        int dropped = STATE.getHiddenPointCount();
                                                        if (STATE.nudgeAllPoints(dx, dy, dz, mc.level)) {
                                                            String dropNote = dropped > 0 ? (", -" + dropped + " poin ekstra") : "";
                                                            ctx.getSource().sendFeedback(Component.literal(
                                                                    "§b[PathGen] §eSeluruh hologram digeser (" + dx + ", " + dy + ", " + dz + ") §7(Auto-Hide reset" + dropNote + ", Z=Undo)."));
                                                        } else {
                                                            ctx.getSource().sendFeedback(Component.literal("§cBelum ada poin untuk digeser."));
                                                        }
                                                        return 1;
                                                    })))))
                    .then(ClientCommands.literal("rotate")
                            .executes(ctx -> {
                                Minecraft mc = Minecraft.getInstance();
                                int dropped = STATE.getHiddenPointCount();
                                if (STATE.rotatePoints90(true, mc.level)) {
                                    String dropNote = dropped > 0 ? (", -" + dropped + " poin ekstra") : "";
                                    ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §fHologram diputar 90° CW §7(Auto-Hide reset" + dropNote + ", Z=Undo)."));
                                } else {
                                    ctx.getSource().sendFeedback(Component.literal("§cButuh minimal 2 poin untuk memutar hologram."));
                                }
                                return 1;
                            })
                            .then(ClientCommands.literal("cw").executes(ctx -> {
                                Minecraft mc = Minecraft.getInstance();
                                int dropped = STATE.getHiddenPointCount();
                                if (STATE.rotatePoints90(true, mc.level)) {
                                    String dropNote = dropped > 0 ? (", -" + dropped + " poin ekstra") : "";
                                    ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §fHologram diputar 90° CW §7(Auto-Hide reset" + dropNote + ", Z=Undo)."));
                                } else {
                                    ctx.getSource().sendFeedback(Component.literal("§cButuh minimal 2 poin untuk memutar hologram."));
                                }
                                return 1;
                            }))
                            .then(ClientCommands.literal("ccw").executes(ctx -> {
                                Minecraft mc = Minecraft.getInstance();
                                int dropped = STATE.getHiddenPointCount();
                                if (STATE.rotatePoints90(false, mc.level)) {
                                    String dropNote = dropped > 0 ? (", -" + dropped + " poin ekstra") : "";
                                    ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §fHologram diputar 90° CCW §7(Auto-Hide reset" + dropNote + ", Z=Undo)."));
                                } else {
                                    ctx.getSource().sendFeedback(Component.literal("§cButuh minimal 2 poin untuk memutar hologram."));
                                }
                                return 1;
                            })))
                    .then(ClientCommands.literal("hud")
                            .then(ClientCommands.argument("pos", StringArgumentType.word()).executes(ctx -> {
                                String raw = StringArgumentType.getString(ctx, "pos");
                                PathState.HudPosition hp = PathState.HudPosition.tryFromString(raw);
                                if (hp == null) {
                                    ctx.getSource().sendFeedback(Component.literal(
                                            "§cPosisi HUD tidak dikenal. Pilihan: §ftop, left, right, bottom, off"));
                                    return 0;
                                }
                                STATE.setHudPosition(hp);
                                ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §fPosisi HUD: " + hp.getDisplayName()));
                                return 1;
                            })))
                    .then(ClientCommands.literal("undo").executes(ctx -> {
                        Minecraft mc = Minecraft.getInstance();
                        String undone = STATE.undoLastAction(mc.level);
                        if (undone != null) {
                            ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §eUndo: §f" + undone));
                        } else {
                            ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §7Tidak ada aksi untuk di-Undo."));
                        }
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
                                String raw = StringArgumentType.getString(ctx, "type");
                                ShapeMode m = ShapeMode.tryFromString(raw);
                                if (m == null) {
                                    ctx.getSource().sendFeedback(Component.literal(
                                            "§cMode '" + raw + "' tidak dikenal. Pilihan: §fnatural_path, curve, arch, circle, square"));
                                    return 0;
                                }
                                STATE.setMode(m, mc.level);
                                int hidden = STATE.getHiddenPointCount();
                                String hiddenNote = hidden > 0 ? (" §7(" + hidden + " poin ekstra disembunyikan)") : "";
                                ctx.getSource().sendFeedback(Component.literal("§b[PathGen] §fMode: " + m.getDisplayName() + hiddenNote));
                                return 1;
                            })))
                    .then(ClientCommands.literal("save")
                            .executes(ctx -> {
                                if (STATE.getPoints().isEmpty()) {
                                    ctx.getSource().sendFeedback(Component.literal("§eBelum ada poin untuk disimpan."));
                                    return 0;
                                }
                                boolean ok = STATE.savePreset("default");
                                int hidden = STATE.getHiddenPointCount();
                                String hNote = (ok && hidden > 0) ? (" §7(2 poin aktif; " + hidden + " ekstra dilewati)") : "";
                                ctx.getSource().sendFeedback(Component.literal(ok ? ("§aPreset 'default' disimpan." + hNote) : "§cGagal simpan."));
                                return 1;
                            })
                            .then(ClientCommands.argument("name", StringArgumentType.word()).executes(ctx -> {
                                if (STATE.getPoints().isEmpty()) {
                                    ctx.getSource().sendFeedback(Component.literal("§eBelum ada poin untuk disimpan."));
                                    return 0;
                                }
                                String n = StringArgumentType.getString(ctx, "name");
                                boolean ok = STATE.savePreset(n);
                                int hidden = STATE.getHiddenPointCount();
                                String hNote = (ok && hidden > 0) ? (" §7(2 poin aktif; " + hidden + " ekstra dilewati)") : "";
                                ctx.getSource().sendFeedback(Component.literal(ok ? ("§aPreset '" + n + "' disimpan." + hNote) : "§cGagal simpan."));
                                return 1;
                            })))
                    .then(ClientCommands.literal("load")
                            .executes(ctx -> {
                                Minecraft mc = Minecraft.getInstance();
                                boolean ok = STATE.loadPreset("default", mc.level);
                                ctx.getSource().sendFeedback(Component.literal(ok ? "§aPreset 'default' dimuat." : "§cPreset 'default' tidak ditemukan/rusak."));
                                return 1;
                            })
                            .then(ClientCommands.argument("name", StringArgumentType.word())
                                    .executes(ctx -> {
                                        Minecraft mc = Minecraft.getInstance();
                                        String n = StringArgumentType.getString(ctx, "name");
                                        boolean ok = STATE.loadPreset(n, mc.level);
                                        ctx.getSource().sendFeedback(Component.literal(ok ? "§aPreset '" + n + "' dimuat." : "§cPreset '" + n + "' tidak ditemukan/rusak."));
                                        return 1;
                                    })
                                    .then(ClientCommands.literal("here").executes(ctx -> {
                                        Minecraft mc = Minecraft.getInstance();
                                        if (mc.player == null || mc.level == null) return 0;
                                        String n = StringArgumentType.getString(ctx, "name");
                                        BlockPos anchor = resolveTargetBlock(mc.level, mc.player.blockPosition());
                                        boolean ok = STATE.loadPresetAt(n, anchor, mc.level);
                                        ctx.getSource().sendFeedback(Component.literal(ok
                                                ? "§aPreset '" + n + "' ditempel di posisi kamu!"
                                                : "§cPreset '" + n + "' tidak ditemukan/rusak."));
                                        return 1;
                                    }))))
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
