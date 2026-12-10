package name.modid;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

public class PathGeneratorScreen extends Screen {
    private enum Tab {
        BENTUK("Bentuk"),
        TAMPILAN("Tampilan"),
        POIN("Poin & Nudge"),
        PRESET("Preset");

        final String label;
        Tab(String label) { this.label = label; }
    }

    private static final int PANEL_W = 340;
    private static final int PANEL_H = 232;
    private static final int PRESETS_PER_PAGE = 3;

    private final PathState state;
    private final Screen parent;

    private Tab activeTab = Tab.BENTUK;
    private String statusFeedback = "";
    private int nudgeStep = 1;
    private boolean confirmClearAll = false;

    private String presetNameDraft = "";
    private int presetPage = 0;
    private String confirmDeletePreset = null;
    private List<PathState.PresetInfo> cachedPresets = List.of();

    public PathGeneratorScreen(PathState state) {
        this(state, null);
    }

    public PathGeneratorScreen(PathState state, Screen parent) {
        super(Component.literal("PathGenerator"));
        this.state = state;
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        rebuildWidgets();
    }

    @Override
    protected void rebuildWidgets() {
        clearWidgets();
        addRenderableOnly((graphics, mouseX, mouseY, delta) -> drawPanelBackground(graphics));
        Minecraft mc = Minecraft.getInstance();

        int px = (this.width - PANEL_W) / 2;
        int py = (this.height - PANEL_H) / 2;
        int innerX = px + 8;
        int innerW = PANEL_W - 16; // 324px

        // Header right: Quick ON/OFF toggle visible from every tab
        addRenderableWidget(Button.builder(
                Component.literal(state.isEnabled() ? "§a● ON" : "§c● OFF"),
                b -> {
                    state.toggleEnabled();
                    statusFeedback = state.isEnabled() ? "§aMod diaktifkan." : "§cMod dinonaktifkan.";
                    rebuildWidgets();
                }).bounds(px + PANEL_W - 68, py + 4, 60, 18).build());

        // Tab Bar (4 equal tabs across 324px: 4 * 78 + 3 * 4 = 324)
        Tab[] tabs = Tab.values();
        int tabY = py + 42;
        int tabW = 78;
        int tabGap = 4;
        for (int i = 0; i < tabs.length; i++) {
            Tab tab = tabs[i];
            boolean isCurrent = (tab == activeTab);
            String label = isCurrent ? "§b§l" + tab.label : "§7" + tab.label;
            Button tabBtn = addRenderableWidget(Button.builder(Component.literal(label), b -> {
                activeTab = tab;
                confirmClearAll = false;
                confirmDeletePreset = null;
                if (tab == Tab.PRESET) {
                    cachedPresets = state.listPresets();
                }
                rebuildWidgets();
            }).bounds(innerX + i * (tabW + tabGap), tabY, tabW, 20).build());
            tabBtn.active = !isCurrent;
        }

        int contentY = py + 68;
        switch (activeTab) {
            case BENTUK -> buildShapeTab(mc, innerX, contentY, innerW);
            case TAMPILAN -> buildVisualTab(mc, innerX, contentY, innerW);
            case POIN -> buildPointsTab(mc, innerX, contentY, innerW);
            case PRESET -> buildPresetTab(mc, innerX, contentY, innerW);
        }

        // Footer right: Close button
        addRenderableWidget(Button.builder(Component.literal("Tutup"), b -> onClose())
                .bounds(px + PANEL_W - 78, py + PANEL_H - 25, 70, 19).build());
    }

    private void buildShapeTab(Minecraft mc, int x, int y, int w) {
        int row = 24;

        // Row 0: Shape Mode selector + Fill toggle (Circle/Square)
        addRenderableWidget(Button.builder(
                Component.literal("Bentuk: §b" + state.getMode().getDisplayName()),
                b -> {
                    state.setMode(state.getMode().next(), mc.level);
                    int hidden = state.getHiddenPointCount();
                    statusFeedback = hidden > 0
                            ? "Mode: §b" + state.getMode().getDisplayName() + " §7(" + hidden + " poin ekstra disembunyikan)"
                            : "Mode diganti ke §b" + state.getMode().getDisplayName();
                    rebuildWidgets();
                }).bounds(x, y, 200, 20).build());

        Button fillBtn = addRenderableWidget(Button.builder(
                Component.literal("Isian: " + (state.isFilled() ? "§ePenuh" : "§bKosong")),
                b -> {
                    state.toggleFilled(mc.level);
                    rebuildWidgets();
                }).bounds(x + 204, y, 120, 20).build());
        fillBtn.active = state.getMode().supportsFill();

        // Row 1: Width Slider (1 - 25)
        addRenderableWidget(new IntSlider(
                x, y + row, w, 20,
                1, PathState.MAX_WIDTH, 1, state.getWidth(),
                v -> "Lebar: §b" + v + " blok",
                v -> state.setWidth(v, mc.level)
        ));

        // Row 2: Height / Extrude Slider (1 - 32)
        addRenderableWidget(new IntSlider(
                x, y + row * 2, w, 20,
                1, PathState.MAX_HEIGHT, 1, state.getHeight(),
                v -> "Tinggi (Extrude): §b" + v + " blok",
                v -> state.setHeight(v, mc.level)
        ));

        // Row 3: Context-aware Curve / Arch / Dedicated 3+pt Spline Tension Slider
        boolean curveActive = state.getMode().supportsCurveOffset();
        boolean isMultiPointSpline = state.getMode().supportsMultiPoint() && state.getPoints().size() >= 3;

        if (isMultiPointSpline) {
            addRenderableWidget(new IntSlider(
                    x, y + row * 3, 274, 20,
                    0, 100, 5, state.getSplineTension(),
                    v -> "Tension Spline (3+P): §e" + v + "%",
                    v -> state.setSplineTension(v, mc.level)
            ));

            addRenderableWidget(Button.builder(Component.literal("Reset"), b -> {
                state.setSplineTension(PathState.DEFAULT_SPLINE_TENSION, mc.level);
                statusFeedback = "§eTension spline di-reset ke 50% (Catmull-Rom).";
                rebuildWidgets();
            }).bounds(x + 278, y + row * 3, 46, 20).build());
        } else {
            String curvePrefix = state.getMode() == ShapeMode.ARCH ? "Tinggi Arch: " : "Lengkung (2P): ";
            IntSlider curveSlider = addRenderableWidget(new IntSlider(
                    x, y + row * 3, 274, 20,
                    PathState.MIN_CURVE_OFFSET, PathState.MAX_CURVE_OFFSET, 1, state.getCurveOffset(),
                    v -> curvePrefix + "§e" + (v > 0 ? "+" + v : String.valueOf(v)),
                    v -> state.setCurveOffset(v, mc.level)
            ));
            curveSlider.active = curveActive;

            Button resetCurveBtn = addRenderableWidget(Button.builder(Component.literal("Reset 0"), b -> {
                state.setCurveOffset(0, mc.level);
                statusFeedback = "§eLengkung di-reset ke 0.";
                rebuildWidgets();
            }).bounds(x + 278, y + row * 3, 46, 20).build());
            resetCurveBtn.active = curveActive;
        }

        // Row 4: Natural Roughness Slider (0% - 100%) + Re-roll Seed button
        boolean natActive = state.getMode() == ShapeMode.NATURAL_PATH;

        IntSlider natSlider = addRenderableWidget(new IntSlider(
                x, y + row * 4, 236, 20,
                0, 100, 5, state.getNaturalRoughness(),
                v -> "Acak Natural: §a" + v + "%",
                v -> state.setNaturalRoughness(v, mc.level)
        ));
        natSlider.active = natActive;

        Button seedBtn = addRenderableWidget(Button.builder(Component.literal("Acak Seed"), b -> {
            state.rerollSeed(mc.level);
            statusFeedback = "§ePola natural diacak ulang.";
            rebuildWidgets();
        }).bounds(x + 240, y + row * 4, 84, 20).build());
        seedBtn.active = natActive;
    }

    private void buildVisualTab(Minecraft mc, int x, int y, int w) {
        int row = 24;
        int halfW = 160; // 160 + 4 + 160 = 324

        // Row 0: Position Mode & Follow Terrain
        addRenderableWidget(Button.builder(
                Component.literal("Posisi: " + (state.isBuildAboveGround() ? "§eDi Atas (+1Y)" : "§aNempel Blok")),
                b -> {
                    state.toggleBuildAboveGround(mc.level);
                    rebuildWidgets();
                }).bounds(x, y, halfW, 20).build());

        String terrainLabel = !state.isFollowTerrain()
                ? "§7OFF"
                : (state.isCaveMode() ? "§eGua/Atap" : "§aPermukaan");
        addRenderableWidget(Button.builder(
                Component.literal("Tanah: " + terrainLabel),
                b -> {
                    state.cycleTerrainMode(mc.level);
                    statusFeedback = !state.isFollowTerrain()
                            ? "§7Ikuti Tanah dimatikan."
                            : (state.isCaveMode()
                                    ? "§eMode Gua/Atap: prioritaskan lantai di bawah atap."
                                    : "§aMode Permukaan: prioritaskan permukaan bukit.");
                    rebuildWidgets();
                }).bounds(x + halfW + 4, y, halfW, 20).build());

        // Row 1: Smart Auto-Hide, Live Preview & HUD Position (106 + 4 + 106 + 4 + 104 = 324)
        addRenderableWidget(Button.builder(
                Component.literal("Auto-Hide: " + (state.isHidePlacedBlocks() ? "§aON" : "§7OFF")),
                b -> {
                    state.toggleHidePlacedBlocks();
                    rebuildWidgets();
                }).bounds(x, y + row, 106, 20).build());

        addRenderableWidget(Button.builder(
                Component.literal("Preview: " + (state.isLivePreview() ? "§aON" : "§7OFF")),
                b -> {
                    state.toggleLivePreview();
                    rebuildWidgets();
                }).bounds(x + 110, y + row, 106, 20).build());

        String hudCol = state.getHudPosition() == PathState.HudPosition.HIDDEN ? "§7" : "§b";
        addRenderableWidget(Button.builder(
                Component.literal("HUD: " + hudCol + state.getHudPosition().getShortName()),
                b -> {
                    state.nextHudPosition();
                    statusFeedback = "§bPosisi HUD: " + state.getHudPosition().getDisplayName();
                    rebuildWidgets();
                }).bounds(x + 220, y + row, 104, 20).build());

        // Row 2: Color + Layer Mode + Layer Y (- / Y / +) -> 106 + 4 + 106 + 4 + 22 + 2 + 56 + 2 + 22 = 324
        addRenderableWidget(Button.builder(
                Component.literal("Warna: " + state.getColor().displayName),
                b -> {
                    state.nextColor();
                    rebuildWidgets();
                }).bounds(x, y + row * 2, 106, 20).build());

        String layerShort = switch (state.getLayerMode()) {
            case ALL -> "§7Semua";
            case SINGLE -> "§e1 Y";
            case BELOW_EQUAL -> "§b<= Y";
        };
        addRenderableWidget(Button.builder(
                Component.literal("Layer: " + layerShort),
                b -> {
                    state.nextLayerMode();
                    statusFeedback = "§bMode Layer: " + state.getLayerMode().getDisplayName();
                    rebuildWidgets();
                }).bounds(x + 110, y + row * 2, 106, 20).build());

        boolean layerActive = state.getLayerMode() != PathState.LayerMode.ALL;

        addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            state.stepLayerY(-1);
            rebuildWidgets();
        }).bounds(x + 220, y + row * 2, 22, 20).build()).active = layerActive;

        addRenderableWidget(Button.builder(Component.literal("Y:" + state.getActiveLayerY()), b -> {
            if (mc.player != null) {
                state.setActiveLayerY(mc.player.blockPosition().getY());
                statusFeedback = "§eLayer Y diset ke posisi pemain (" + state.getActiveLayerY() + ").";
                rebuildWidgets();
            }
        }).bounds(x + 244, y + row * 2, 56, 20).build()).active = layerActive;

        addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            state.stepLayerY(1);
            rebuildWidgets();
        }).bounds(x + 302, y + row * 2, 22, 20).build()).active = layerActive;

        // Row 3: Opacity Slider (15% - 80%)
        addRenderableWidget(new IntSlider(
                x, y + row * 3, w, 20,
                PathState.MIN_OPACITY, PathState.MAX_OPACITY, 5, state.getOpacity(),
                v -> "Transparansi Hologram: §b" + v + "%",
                state::setOpacity
        ));

        // Row 4: Render Distance Slider (64 - 256)
        addRenderableWidget(new IntSlider(
                x, y + row * 4, w, 20,
                PathState.MIN_RENDER_DIST, PathState.MAX_RENDER_DIST, 16, state.getRenderDistance(),
                v -> "Jarak Render: §b" + v + " blok",
                state::setRenderDistance
        ));
    }

    private void buildPointsTab(Minecraft mc, int x, int y, int w) {
        int row = 24;
        boolean inWorld = mc.player != null && mc.level != null;
        List<BlockPos> pts = state.getActivePoints();
        int count = pts.size();
        int selIdx = state.getSelectedPointIndex();
        boolean moveAll = state.isNudgeAllMode();

        // Row 0: Point selector (also selects which point Sneak+Scroll nudges when Target = 1 Poin)
        addRenderableWidget(Button.builder(Component.literal("< Prev"), b -> {
            if (count > 0) {
                state.setSelectedPointIndex((selIdx - 1 + count) % count);
                rebuildWidgets();
            }
        }).bounds(x, y, 56, 20).build()).active = count > 1 && !moveAll;

        String ptLabel;
        if (count == 0) {
            ptLabel = "Belum ada poin terpasang";
        } else if (moveAll) {
            ptLabel = String.format("§eMode: Geser Semua (%d poin)", count);
        } else {
            ptLabel = String.format("Poin %d/%d: (%s)", selIdx + 1, count, pts.get(selIdx).toShortString());
        }
        addRenderableWidget(Button.builder(Component.literal(ptLabel), b -> {})
                .bounds(x + 60, y, 204, 20).build()).active = false;

        addRenderableWidget(Button.builder(Component.literal("Next >"), b -> {
            if (count > 0) {
                state.setSelectedPointIndex((selIdx + 1) % count);
                rebuildWidgets();
            }
        }).bounds(x + 268, y, 56, 20).build()).active = count > 1 && !moveAll;

        boolean canNudge = count > 0;

        // Row 1: Nudge X & Target (1 Poin / Semua) + Step (1 / 5) -> 88 + 4 + 64 = 156
        addRenderableWidget(Button.builder(Component.literal("X -" + nudgeStep), b -> {
            int dropped = state.getHiddenPointCount();
            boolean ok = moveAll ? state.nudgeAllPoints(-nudgeStep, 0, 0, mc.level)
                    : state.nudgePoint(selIdx, -nudgeStep, 0, 0, mc.level);
            if (ok) {
                String dropMsg = dropped > 0 ? " §7(+" + dropped + " ekstra dihapus)" : "";
                statusFeedback = (moveAll ? "§eSemua poin" : "§bPoin " + (selIdx + 1)) + " digeser X -" + nudgeStep + dropMsg;
                rebuildWidgets();
            }
        }).bounds(x + 64, y + row, 46, 20).build()).active = canNudge;

        addRenderableWidget(Button.builder(Component.literal("X +" + nudgeStep), b -> {
            int dropped = state.getHiddenPointCount();
            boolean ok = moveAll ? state.nudgeAllPoints(nudgeStep, 0, 0, mc.level)
                    : state.nudgePoint(selIdx, nudgeStep, 0, 0, mc.level);
            if (ok) {
                String dropMsg = dropped > 0 ? " §7(+" + dropped + " ekstra dihapus)" : "";
                statusFeedback = (moveAll ? "§eSemua poin" : "§bPoin " + (selIdx + 1)) + " digeser X +" + nudgeStep + dropMsg;
                rebuildWidgets();
            }
        }).bounds(x + 114, y + row, 46, 20).build()).active = canNudge;

        addRenderableWidget(Button.builder(
                Component.literal(moveAll ? "Geser: §eSemua" : "Geser: §b1 Poin"),
                b -> {
                    state.toggleNudgeAllMode();
                    statusFeedback = state.isNudgeAllMode()
                            ? "§eGeser Semua aktif (reset Auto-Hide, Z=Undo)."
                            : "§bMode Geser 1 Poin aktif.";
                    rebuildWidgets();
                }).bounds(x + 168, y + row, 92, 20).build());

        addRenderableWidget(Button.builder(
                Component.literal("Step: §e" + nudgeStep),
                b -> {
                    nudgeStep = (nudgeStep == 1) ? 5 : 1;
                    rebuildWidgets();
                }).bounds(x + 264, y + row, 60, 20).build());

        // Row 2: Nudge Y & Add Point at Feet + Rotate 90° -> 90 + 4 + 62 = 156
        addRenderableWidget(Button.builder(Component.literal("Y -" + nudgeStep), b -> {
            int dropped = state.getHiddenPointCount();
            boolean ok = moveAll ? state.nudgeAllPoints(0, -nudgeStep, 0, mc.level)
                    : state.nudgePoint(selIdx, 0, -nudgeStep, 0, mc.level);
            if (ok) {
                String dropMsg = dropped > 0 ? " §7(+" + dropped + " ekstra dihapus)" : "";
                statusFeedback = state.isFollowTerrain() && state.getMode() != ShapeMode.ARCH
                        ? "§eY digeser (matikan Tanah utk bebas Y)" + dropMsg
                        : (moveAll ? "§eSemua poin" : "§bPoin " + (selIdx + 1)) + " digeser Y -" + nudgeStep + dropMsg;
                rebuildWidgets();
            }
        }).bounds(x + 64, y + row * 2, 46, 20).build()).active = canNudge;

        addRenderableWidget(Button.builder(Component.literal("Y +" + nudgeStep), b -> {
            int dropped = state.getHiddenPointCount();
            boolean ok = moveAll ? state.nudgeAllPoints(0, nudgeStep, 0, mc.level)
                    : state.nudgePoint(selIdx, 0, nudgeStep, 0, mc.level);
            if (ok) {
                String dropMsg = dropped > 0 ? " §7(+" + dropped + " ekstra dihapus)" : "";
                statusFeedback = state.isFollowTerrain() && state.getMode() != ShapeMode.ARCH
                        ? "§eY digeser (matikan Tanah utk bebas Y)" + dropMsg
                        : (moveAll ? "§eSemua poin" : "§bPoin " + (selIdx + 1)) + " digeser Y +" + nudgeStep + dropMsg;
                rebuildWidgets();
            }
        }).bounds(x + 114, y + row * 2, 46, 20).build()).active = canNudge;

        addRenderableWidget(Button.builder(Component.literal("§a+ Poin Kaki"), b -> {
            if (mc.player != null && mc.level != null) {
                int dropped = state.getHiddenPointCount();
                BlockPos target = PathGeneratorClient.resolveTargetBlock(mc.level, mc.player.blockPosition());
                if (state.getPoints().isEmpty()) {
                    state.setFirstPoint(target, mc.level);
                } else {
                    state.addPoint(target, mc.level);
                }
                String dropMsg = dropped > 0 ? " §7(+" + dropped + " ekstra dihapus)" : "";
                statusFeedback = "§aPoin ditambah di " + target.toShortString() + dropMsg;
                rebuildWidgets();
            }
        }).bounds(x + 168, y + row * 2, 90, 20).build()).active = inWorld;

        addRenderableWidget(Button.builder(Component.literal("§bPutar 90°"), b -> {
            int dropped = state.getHiddenPointCount();
            if (state.rotatePoints90(true, mc.level)) {
                statusFeedback = dropped > 0
                        ? "§bDiputar 90° (Auto-Hide reset, -" + dropped + " ekstra)."
                        : "§bDiputar 90° (Auto-Hide reset, Z=Undo).";
                rebuildWidgets();
            }
        }).bounds(x + 262, y + row * 2, 62, 20).build()).active = count >= 2;

        // Row 3: Nudge Z & Refresh Contour
        addRenderableWidget(Button.builder(Component.literal("Z -" + nudgeStep), b -> {
            int dropped = state.getHiddenPointCount();
            boolean ok = moveAll ? state.nudgeAllPoints(0, 0, -nudgeStep, mc.level)
                    : state.nudgePoint(selIdx, 0, 0, -nudgeStep, mc.level);
            if (ok) {
                String dropMsg = dropped > 0 ? " §7(+" + dropped + " ekstra dihapus)" : "";
                statusFeedback = (moveAll ? "§eSemua poin" : "§bPoin " + (selIdx + 1)) + " digeser Z -" + nudgeStep + dropMsg;
                rebuildWidgets();
            }
        }).bounds(x + 64, y + row * 3, 46, 20).build()).active = canNudge;

        addRenderableWidget(Button.builder(Component.literal("Z +" + nudgeStep), b -> {
            int dropped = state.getHiddenPointCount();
            boolean ok = moveAll ? state.nudgeAllPoints(0, 0, nudgeStep, mc.level)
                    : state.nudgePoint(selIdx, 0, 0, nudgeStep, mc.level);
            if (ok) {
                String dropMsg = dropped > 0 ? " §7(+" + dropped + " ekstra dihapus)" : "";
                statusFeedback = (moveAll ? "§eSemua poin" : "§bPoin " + (selIdx + 1)) + " digeser Z +" + nudgeStep + dropMsg;
                rebuildWidgets();
            }
        }).bounds(x + 114, y + row * 3, 46, 20).build()).active = canNudge;

        addRenderableWidget(Button.builder(Component.literal("§eRefresh Kontur Tanah"), b -> {
            state.refreshTerrain(mc.level);
            statusFeedback = "§aKontur & Auto-Hide di-reset (Z=Undo).";
            rebuildWidgets();
        }).bounds(x + 168, y + row * 3, 156, 20).build()).active = inWorld && count >= 2;

        // Row 4: Full Undo & Clear All (2-click confirm)
        String undoBtnLabel = state.canUndo()
                ? "Undo (" + state.getUndoCount() + "): §e" + state.getNextUndoLabel()
                : "Undo (Kosong)";
        if (undoBtnLabel.length() > 26) {
            undoBtnLabel = "Undo Aksi (" + state.getUndoCount() + ")";
        }
        addRenderableWidget(Button.builder(Component.literal(undoBtnLabel), b -> {
            confirmClearAll = false;
            String undone = state.undoLastAction(mc.level);
            if (undone != null) {
                statusFeedback = "§eUndo: " + undone;
                rebuildWidgets();
            }
        }).bounds(x, y + row * 4, 160, 20).build()).active = state.canUndo();

        String clearText = confirmClearAll ? "§c§lKlik Lagi: Yakin Hapus?" : "§cHapus Semua Poin";
        addRenderableWidget(Button.builder(Component.literal(clearText), b -> {
            if (!confirmClearAll) {
                confirmClearAll = true;
                statusFeedback = "§cKlik tombol sekali lagi untuk menghapus semua.";
                rebuildWidgets();
            } else {
                confirmClearAll = false;
                state.clearPoints();
                statusFeedback = "§eSemua poin dihapus (tekan Z untuk Undo).";
                rebuildWidgets();
            }
        }).bounds(x + 164, y + row * 4, 160, 20).build()).active = count > 0;
    }

    private void buildPresetTab(Minecraft mc, int x, int y, int w) {
        cachedPresets = state.listPresets();
        int totalPages = Math.max(1, (int) Math.ceil(cachedPresets.size() / (double) PRESETS_PER_PAGE));
        if (presetPage >= totalPages) presetPage = totalPages - 1;
        if (presetPage < 0) presetPage = 0;

        // Row 0: Preset Name EditBox + Save button
        EditBox nameBox = new EditBox(this.font, x, y, 212, 20, Component.literal("Nama Preset"));
        nameBox.setMaxLength(24);
        nameBox.setValue(presetNameDraft);
        nameBox.setResponder(val -> this.presetNameDraft = val);
        addRenderableWidget(nameBox);

        Button saveBtn = addRenderableWidget(Button.builder(Component.literal("§aSimpan Preset"), b -> {
            if (state.getPoints().isEmpty()) {
                statusFeedback = "§eBelum ada poin untuk disimpan.";
                return;
            }
            String targetName = presetNameDraft.trim().isEmpty() ? state.generateNextPresetName() : presetNameDraft;
            String clean = PathState.sanitizePresetName(targetName);
            if (clean.isEmpty()) {
                statusFeedback = "§cNama preset hanya boleh huruf/angka/_/-";
            } else if (state.savePreset(clean)) {
                presetNameDraft = clean;
                confirmDeletePreset = null;
                int hidden = state.getHiddenPointCount();
                statusFeedback = hidden > 0
                        ? "§aPreset '" + clean + "' disimpan §7(2 poin aktif; " + hidden + " ekstra dilewati)"
                        : "§aPreset '" + clean + "' disimpan!";
                rebuildWidgets();
            } else {
                statusFeedback = "§cGagal menyimpan preset.";
            }
        }).bounds(x + 216, y, 108, 20).build());
        saveBtn.active = (mc.level != null && !state.getPoints().isEmpty());

        // Rows 1-3: 3 Preset Slots per page (150 + 4 + 42 + 4 + 62 + 4 + 58 = 324)
        boolean inWorld = mc.level != null && mc.player != null;
        int startIdx = presetPage * PRESETS_PER_PAGE;
        for (int i = 0; i < PRESETS_PER_PAGE; i++) {
            int idx = startIdx + i;
            if (idx >= cachedPresets.size()) break;
            PathState.PresetInfo info = cachedPresets.get(idx);
            int rowY = y + 26 + i * 24;

            String shortName = info.name().length() > 14 ? info.name().substring(0, 13) + "…" : info.name();
            String summary = String.format("%s §7(%dp)", shortName, info.pointCount());
            addRenderableWidget(Button.builder(Component.literal(summary), b -> {
                presetNameDraft = info.name();
                rebuildWidgets();
            }).bounds(x, rowY, 150, 20).build());

            addRenderableWidget(Button.builder(Component.literal("§bMuat"), b -> {
                confirmDeletePreset = null;
                if (mc.level == null) {
                    statusFeedback = "§eMasuk ke world dulu untuk memuat preset.";
                    return;
                }
                if (state.loadPreset(info.name(), mc.level)) {
                    statusFeedback = "§aPreset '" + info.name() + "' dimuat (posisi asli)!";
                    rebuildWidgets();
                } else {
                    statusFeedback = "§cGagal memuat preset (file rusak/hilang).";
                }
            }).bounds(x + 154, rowY, 42, 20).build()).active = (mc.level != null);

            addRenderableWidget(Button.builder(Component.literal("§aDi Sini"), b -> {
                confirmDeletePreset = null;
                if (mc.level == null || mc.player == null) {
                    statusFeedback = "§eMasuk ke world dulu untuk menempel preset.";
                    return;
                }
                BlockPos anchor = PathGeneratorClient.resolveTargetBlock(mc.level, mc.player.blockPosition());
                if (state.loadPresetAt(info.name(), anchor, mc.level)) {
                    statusFeedback = "§aPreset '" + info.name() + "' ditempel di posisi kamu!";
                    rebuildWidgets();
                } else {
                    statusFeedback = "§cGagal memuat preset (file rusak/hilang).";
                }
            }).bounds(x + 200, rowY, 62, 20).build()).active = inWorld;

            boolean isConfirming = info.name().equals(confirmDeletePreset);
            addRenderableWidget(Button.builder(
                    Component.literal(isConfirming ? "§c§lYakin?" : "§cHapus"),
                    b -> {
                        if (!isConfirming) {
                            confirmDeletePreset = info.name();
                            statusFeedback = "§cKlik 'Yakin?' untuk hapus '" + info.name() + "'.";
                            rebuildWidgets();
                        } else {
                            confirmDeletePreset = null;
                            if (state.deletePreset(info.name())) {
                                statusFeedback = "§ePreset '" + info.name() + "' dihapus.";
                            } else {
                                statusFeedback = "§cGagal menghapus preset.";
                            }
                            rebuildWidgets();
                        }
                    }).bounds(x + 266, rowY, 58, 20).build());
        }

        // Row 4: Pagination bar
        int navY = y + 100;
        addRenderableWidget(Button.builder(Component.literal("< Prev"), b -> {
            if (presetPage > 0) {
                presetPage--;
                confirmDeletePreset = null;
                rebuildWidgets();
            }
        }).bounds(x, navY, 64, 18).build()).active = presetPage > 0;

        addRenderableWidget(Button.builder(Component.literal("Next >"), b -> {
            if (presetPage < totalPages - 1) {
                presetPage++;
                confirmDeletePreset = null;
                rebuildWidgets();
            }
        }).bounds(x + w - 64, navY, 64, 18).build()).active = presetPage < totalPages - 1;
    }

    private void drawPanelBackground(GuiGraphicsExtractor graphics) {
        int px = (this.width - PANEL_W) / 2;
        int py = (this.height - PANEL_H) / 2;
        int accent = state.isEnabled() ? state.getColor().argb : 0xFFFF5555;

        // Main dark translucent card (rendered after vanilla blur, before widgets)
        graphics.fill(px, py, px + PANEL_W, py + PANEL_H, 0xE20D1524);
        // Header strip
        graphics.fill(px, py, px + PANEL_W, py + 25, 0xFF132038);
        // Accent borders
        graphics.fill(px, py, px + PANEL_W, py + 2, accent);
        graphics.fill(px, py + PANEL_H - 1, px + PANEL_W, py + PANEL_H, 0xFF283C5C);
        graphics.fill(px, py, px + 1, py + PANEL_H, 0xFF283C5C);
        graphics.fill(px + PANEL_W - 1, py, px + PANEL_W, py + PANEL_H, 0xFF283C5C);
        // Divider above footer
        graphics.fill(px + 8, py + PANEL_H - 30, px + PANEL_W - 8, py + PANEL_H - 29, 0xFF223552);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);

        int px = (this.width - PANEL_W) / 2;
        int py = (this.height - PANEL_H) / 2;

        // Header title
        graphics.text(this.font, Component.literal("§lPathGenerator §7v7.11"), px + 10, py + 9, 0xFF26D9FF, true);

        // Live Info Strip
        int visible = state.getCachedVisibleCount();
        String stackText = PathState.formatBlocksWithStacks(visible);
        String layerTag = switch (state.getLayerMode()) {
            case ALL -> "";
            case SINGLE -> " | Y:" + state.getActiveLayerY();
            case BELOW_EQUAL -> " | Y<=" + state.getActiveLayerY();
        };
        String infoLine = String.format("%s%s | Poin:%d | Sisa: %s%s",
                state.getMode().getDisplayName(),
                layerTag,
                state.getActivePointCount(),
                stackText,
                state.isTruncated() ? " §c(MAX)" : "");
        graphics.centeredText(this.font, Component.literal(infoLine), px + PANEL_W / 2, py + 29, 0xFFD8E6FF);

        // Tab-specific labels
        int innerX = px + 10;
        int contentY = py + 68;
        int row = 24;

        switch (activeTab) {
            case BENTUK, TAMPILAN -> {
                // Slider & toggle widgets render their own labels inline
            }
            case POIN -> {
                graphics.text(this.font, Component.literal("Geser X:"), innerX, contentY + row + 6, 0xFFFF8888, true);
                graphics.text(this.font, Component.literal("Geser Y:"), innerX, contentY + row * 2 + 6, 0xFF88FF88, true);
                graphics.text(this.font, Component.literal("Geser Z:"), innerX, contentY + row * 3 + 6, 0xFF88BBFF, true);
            }
            case PRESET -> {
                int totalPages = Math.max(1, (int) Math.ceil(cachedPresets.size() / (double) PRESETS_PER_PAGE));
                if (cachedPresets.isEmpty()) {
                    graphics.centeredText(this.font,
                            Component.literal("§7Belum ada preset tersimpan. Ketik nama lalu klik Simpan."),
                            px + PANEL_W / 2, contentY + 52, 0xFF99AABB);
                }
                String pageTxt = String.format("Hal %d / %d (%d preset)", presetPage + 1, totalPages, cachedPresets.size());
                graphics.centeredText(this.font, Component.literal(pageTxt), px + PANEL_W / 2, contentY + 105, 0xFFBFD4EE);
            }
        }

        // Footer feedback / hint
        String footerMsg = !statusFeedback.isEmpty()
                ? statusFeedback
                : "§7Nugget: Shift+Klik Poin | Shift+Scroll Nudge";
        graphics.text(this.font, Component.literal(footerMsg), px + 10, py + PANEL_H - 19, 0xFFFFFFFF, true);
    }

    @Override
    public void onClose() {
        state.flushAutoSave();
        Minecraft.getInstance().setScreen(this.parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static final class IntSlider extends AbstractSliderButton {
        private final int min;
        private final int max;
        private final int step;
        private final IntFunction<String> labelFormatter;
        private final IntConsumer onChange;
        private int currentValue;

        IntSlider(int x, int y, int width, int height,
                  int min, int max, int step, int initialValue,
                  IntFunction<String> labelFormatter, IntConsumer onChange) {
            super(x, y, width, height, Component.literal(labelFormatter.apply(initialValue)),
                    normalize(initialValue, min, max));
            this.min = min;
            this.max = max;
            this.step = Math.max(1, step);
            this.labelFormatter = labelFormatter;
            this.onChange = onChange;
            this.currentValue = initialValue;
            updateMessage();
        }

        private static double normalize(int val, int min, int max) {
            if (max <= min) return 0.0;
            double norm = (double) (val - min) / (double) (max - min);
            return Math.max(0.0, Math.min(1.0, norm));
        }

        private int denormalize() {
            double raw = min + this.value * (max - min);
            int snapped = min + (int) Math.round((raw - min) / step) * step;
            return Math.max(min, Math.min(max, snapped));
        }

        @Override
        protected void updateMessage() {
            int val = denormalize();
            setMessage(Component.literal(labelFormatter.apply(val)));
        }

        @Override
        protected void applyValue() {
            int val = denormalize();
            if (val != this.currentValue) {
                this.currentValue = val;
                onChange.accept(val);
            }
        }
    }
}
