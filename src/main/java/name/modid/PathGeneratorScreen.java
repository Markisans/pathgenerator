package name.modid;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.List;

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
    private int selectedPointIndex = -1;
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
        if (selectedPointIndex < 0 && !state.getPoints().isEmpty()) {
            selectedPointIndex = state.getPoints().size() - 1;
        }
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
                    statusFeedback = "Mode diganti ke §b" + state.getMode().getDisplayName();
                    rebuildWidgets();
                }).bounds(x, y, 200, 20).build());

        Button fillBtn = addRenderableWidget(Button.builder(
                Component.literal("Isian: " + (state.isFilled() ? "§ePenuh" : "§bKosong")),
                b -> {
                    state.toggleFilled(mc.level);
                    rebuildWidgets();
                }).bounds(x + 204, y, 120, 20).build());
        fillBtn.active = state.getMode().supportsFill();

        // Row 1: Width (1 - 25)
        int ctrlX = x + 112;
        addRenderableWidget(Button.builder(Component.literal("-5"), b -> {
            state.setWidth(state.getWidth() - 5, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX, y + row, 28, 20).build());

        addRenderableWidget(Button.builder(Component.literal("-1"), b -> {
            state.setWidth(state.getWidth() - 1, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX + 30, y + row, 28, 20).build());

        addRenderableWidget(Button.builder(Component.literal(state.getWidth() + " blok"), b -> {})
                .bounds(ctrlX + 60, y + row, 92, 20).build()).active = false;

        addRenderableWidget(Button.builder(Component.literal("+1"), b -> {
            state.setWidth(state.getWidth() + 1, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX + 154, y + row, 28, 20).build());

        addRenderableWidget(Button.builder(Component.literal("+5"), b -> {
            state.setWidth(state.getWidth() + 5, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX + 184, y + row, 28, 20).build());

        // Row 2: Height / Extrude (1 - 32)
        addRenderableWidget(Button.builder(Component.literal("-5"), b -> {
            state.setHeight(state.getHeight() - 5, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX, y + row * 2, 28, 20).build());

        addRenderableWidget(Button.builder(Component.literal("-1"), b -> {
            state.setHeight(state.getHeight() - 1, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX + 30, y + row * 2, 28, 20).build());

        addRenderableWidget(Button.builder(Component.literal(state.getHeight() + " blok"), b -> {})
                .bounds(ctrlX + 60, y + row * 2, 92, 20).build()).active = false;

        addRenderableWidget(Button.builder(Component.literal("+1"), b -> {
            state.setHeight(state.getHeight() + 1, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX + 154, y + row * 2, 28, 20).build());

        addRenderableWidget(Button.builder(Component.literal("+5"), b -> {
            state.setHeight(state.getHeight() + 5, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX + 184, y + row * 2, 28, 20).build());

        // Row 3: Curve / Arch Offset (-30 to +30)
        boolean curveActive = state.getMode().supportsCurveOffset();
        String curveSign = state.getCurveOffset() > 0 ? "+" + state.getCurveOffset() : String.valueOf(state.getCurveOffset());

        addRenderableWidget(Button.builder(Component.literal("-5"), b -> {
            state.setCurveOffset(state.getCurveOffset() - 5, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX, y + row * 3, 28, 20).build()).active = curveActive;

        addRenderableWidget(Button.builder(Component.literal("-1"), b -> {
            state.setCurveOffset(state.getCurveOffset() - 1, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX + 30, y + row * 3, 28, 20).build()).active = curveActive;

        addRenderableWidget(Button.builder(Component.literal(curveSign), b -> {
            state.setCurveOffset(0, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX + 60, y + row * 3, 92, 20).build()).active = curveActive;

        addRenderableWidget(Button.builder(Component.literal("+1"), b -> {
            state.setCurveOffset(state.getCurveOffset() + 1, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX + 154, y + row * 3, 28, 20).build()).active = curveActive;

        addRenderableWidget(Button.builder(Component.literal("+5"), b -> {
            state.setCurveOffset(state.getCurveOffset() + 5, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX + 184, y + row * 3, 28, 20).build()).active = curveActive;

        // Row 4: Natural Roughness & Re-roll Seed (active for Natural Path)
        boolean natActive = state.getMode() == ShapeMode.NATURAL_PATH;

        addRenderableWidget(Button.builder(Component.literal("-10"), b -> {
            state.setNaturalRoughness(state.getNaturalRoughness() - 10, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX, y + row * 4, 32, 20).build()).active = natActive;

        addRenderableWidget(Button.builder(Component.literal(state.getNaturalRoughness() + "%"), b -> {})
                .bounds(ctrlX + 34, y + row * 4, 58, 20).build()).active = false;

        addRenderableWidget(Button.builder(Component.literal("+10"), b -> {
            state.setNaturalRoughness(state.getNaturalRoughness() + 10, mc.level);
            rebuildWidgets();
        }).bounds(ctrlX + 94, y + row * 4, 32, 20).build()).active = natActive;

        addRenderableWidget(Button.builder(Component.literal("Acak Seed"), b -> {
            state.rerollSeed(mc.level);
            statusFeedback = "§ePola natural diacak ulang.";
            rebuildWidgets();
        }).bounds(ctrlX + 130, y + row * 4, 82, 20).build()).active = natActive;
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

        addRenderableWidget(Button.builder(
                Component.literal("Ikuti Tanah: " + (state.isFollowTerrain() ? "§aON (Auto)" : "§7OFF")),
                b -> {
                    state.toggleFollowTerrain(mc.level);
                    rebuildWidgets();
                }).bounds(x + halfW + 4, y, halfW, 20).build());

        // Row 1: Smart Auto-Hide & Live Preview
        addRenderableWidget(Button.builder(
                Component.literal("Auto-Hide: " + (state.isHidePlacedBlocks() ? "§aON" : "§7OFF")),
                b -> {
                    state.toggleHidePlacedBlocks();
                    rebuildWidgets();
                }).bounds(x, y + row, halfW, 20).build());

        addRenderableWidget(Button.builder(
                Component.literal("Live Preview: " + (state.isLivePreview() ? "§aON" : "§7OFF")),
                b -> {
                    state.toggleLivePreview();
                    rebuildWidgets();
                }).bounds(x + halfW + 4, y + row, halfW, 20).build());

        // Row 2: Color & Refresh Contour
        addRenderableWidget(Button.builder(
                Component.literal("Warna: " + state.getColor().displayName),
                b -> {
                    state.nextColor();
                    rebuildWidgets();
                }).bounds(x, y + row * 2, halfW, 20).build());

        addRenderableWidget(Button.builder(
                Component.literal("§eRefresh Kontur Tanah"),
                b -> {
                    state.refreshTerrain(mc.level);
                    statusFeedback = "§aKontur tanah & status blok dipindai ulang!";
                    rebuildWidgets();
                }).bounds(x + halfW + 4, y + row * 2, halfW, 20).build());

        // Row 3: Opacity (15% - 80%)
        int ctrlX = x + 112;
        addRenderableWidget(Button.builder(Component.literal("-10"), b -> {
            state.setOpacity(state.getOpacity() - 10);
            rebuildWidgets();
        }).bounds(ctrlX, y + row * 3, 30, 20).build());

        addRenderableWidget(Button.builder(Component.literal("-5"), b -> {
            state.setOpacity(state.getOpacity() - 5);
            rebuildWidgets();
        }).bounds(ctrlX + 32, y + row * 3, 26, 20).build());

        addRenderableWidget(Button.builder(Component.literal(state.getOpacity() + "%"), b -> {})
                .bounds(ctrlX + 60, y + row * 3, 92, 20).build()).active = false;

        addRenderableWidget(Button.builder(Component.literal("+5"), b -> {
            state.setOpacity(state.getOpacity() + 5);
            rebuildWidgets();
        }).bounds(ctrlX + 154, y + row * 3, 26, 20).build());

        addRenderableWidget(Button.builder(Component.literal("+10"), b -> {
            state.setOpacity(state.getOpacity() + 10);
            rebuildWidgets();
        }).bounds(ctrlX + 182, y + row * 3, 30, 20).build());

        // Row 4: Render Distance (64 - 256)
        addRenderableWidget(Button.builder(Component.literal("-32"), b -> {
            state.setRenderDistance(state.getRenderDistance() - 32);
            rebuildWidgets();
        }).bounds(ctrlX, y + row * 4, 42, 20).build());

        addRenderableWidget(Button.builder(Component.literal(state.getRenderDistance() + " blok"), b -> {})
                .bounds(ctrlX + 44, y + row * 4, 124, 20).build()).active = false;

        addRenderableWidget(Button.builder(Component.literal("+32"), b -> {
            state.setRenderDistance(state.getRenderDistance() + 32);
            rebuildWidgets();
        }).bounds(ctrlX + 170, y + row * 4, 42, 20).build());
    }

    private void buildPointsTab(Minecraft mc, int x, int y, int w) {
        int row = 24;
        List<BlockPos> pts = state.getPoints();
        int count = pts.size();
        if (count == 0) {
            selectedPointIndex = -1;
        } else if (selectedPointIndex < 0 || selectedPointIndex >= count) {
            selectedPointIndex = count - 1;
        }

        // Row 0: Point selector
        addRenderableWidget(Button.builder(Component.literal("< Prev"), b -> {
            if (count > 0) {
                selectedPointIndex = (selectedPointIndex - 1 + count) % count;
                rebuildWidgets();
            }
        }).bounds(x, y, 56, 20).build()).active = count > 1;

        String ptLabel = (selectedPointIndex >= 0 && selectedPointIndex < count)
                ? String.format("Poin %d/%d: (%s)", selectedPointIndex + 1, count, pts.get(selectedPointIndex).toShortString())
                : "Belum ada poin terpasang";
        addRenderableWidget(Button.builder(Component.literal(ptLabel), b -> {})
                .bounds(x + 60, y, 204, 20).build()).active = false;

        addRenderableWidget(Button.builder(Component.literal("Next >"), b -> {
            if (count > 0) {
                selectedPointIndex = (selectedPointIndex + 1) % count;
                rebuildWidgets();
            }
        }).bounds(x + 268, y, 56, 20).build()).active = count > 1;

        boolean hasSel = selectedPointIndex >= 0 && selectedPointIndex < count;

        // Row 1: Nudge X & Step Size toggle
        addRenderableWidget(Button.builder(Component.literal("X -" + nudgeStep), b -> {
            if (state.nudgePoint(selectedPointIndex, -nudgeStep, 0, 0, mc.level)) {
                statusFeedback = "§bPoin " + (selectedPointIndex + 1) + " digeser X -" + nudgeStep;
                rebuildWidgets();
            }
        }).bounds(x + 64, y + row, 46, 20).build()).active = hasSel;

        addRenderableWidget(Button.builder(Component.literal("X +" + nudgeStep), b -> {
            if (state.nudgePoint(selectedPointIndex, nudgeStep, 0, 0, mc.level)) {
                statusFeedback = "§bPoin " + (selectedPointIndex + 1) + " digeser X +" + nudgeStep;
                rebuildWidgets();
            }
        }).bounds(x + 114, y + row, 46, 20).build()).active = hasSel;

        addRenderableWidget(Button.builder(
                Component.literal("Langkah Geser: §e" + nudgeStep + " blok"),
                b -> {
                    nudgeStep = (nudgeStep == 1) ? 5 : 1;
                    rebuildWidgets();
                }).bounds(x + 168, y + row, 156, 20).build());

        // Row 2: Nudge Y & Add Point at Player Feet
        addRenderableWidget(Button.builder(Component.literal("Y -" + nudgeStep), b -> {
            if (state.nudgePoint(selectedPointIndex, 0, -nudgeStep, 0, mc.level)) {
                statusFeedback = state.isFollowTerrain() && state.getMode() != ShapeMode.ARCH
                        ? "§eY digeser (matikan Ikuti Tanah utk bebas Y)"
                        : "§bPoin " + (selectedPointIndex + 1) + " digeser Y -" + nudgeStep;
                rebuildWidgets();
            }
        }).bounds(x + 64, y + row * 2, 46, 20).build()).active = hasSel;

        addRenderableWidget(Button.builder(Component.literal("Y +" + nudgeStep), b -> {
            if (state.nudgePoint(selectedPointIndex, 0, nudgeStep, 0, mc.level)) {
                statusFeedback = state.isFollowTerrain() && state.getMode() != ShapeMode.ARCH
                        ? "§eY digeser (matikan Ikuti Tanah utk bebas Y)"
                        : "§bPoin " + (selectedPointIndex + 1) + " digeser Y +" + nudgeStep;
                rebuildWidgets();
            }
        }).bounds(x + 114, y + row * 2, 46, 20).build()).active = hasSel;

        addRenderableWidget(Button.builder(Component.literal("§a+ Poin di Posisi Kaki"), b -> {
            if (mc.player != null && mc.level != null) {
                BlockPos target = PathGeneratorClient.resolveTargetBlock(mc.level, mc.player.blockPosition());
                if (state.getPoints().isEmpty()) {
                    state.setFirstPoint(target, mc.level);
                } else {
                    state.addPoint(target, mc.level);
                }
                selectedPointIndex = state.getPoints().size() - 1;
                statusFeedback = "§aPoin ditambah di " + target.toShortString();
                rebuildWidgets();
            }
        }).bounds(x + 168, y + row * 2, 156, 20).build());

        // Row 3: Nudge Z & Refresh Contour
        addRenderableWidget(Button.builder(Component.literal("Z -" + nudgeStep), b -> {
            if (state.nudgePoint(selectedPointIndex, 0, 0, -nudgeStep, mc.level)) {
                statusFeedback = "§bPoin " + (selectedPointIndex + 1) + " digeser Z -" + nudgeStep;
                rebuildWidgets();
            }
        }).bounds(x + 64, y + row * 3, 46, 20).build()).active = hasSel;

        addRenderableWidget(Button.builder(Component.literal("Z +" + nudgeStep), b -> {
            if (state.nudgePoint(selectedPointIndex, 0, 0, nudgeStep, mc.level)) {
                statusFeedback = "§bPoin " + (selectedPointIndex + 1) + " digeser Z +" + nudgeStep;
                rebuildWidgets();
            }
        }).bounds(x + 114, y + row * 3, 46, 20).build()).active = hasSel;

        addRenderableWidget(Button.builder(Component.literal("§eRefresh Kontur Tanah"), b -> {
            state.refreshTerrain(mc.level);
            statusFeedback = "§aKontur tanah dipindai ulang.";
            rebuildWidgets();
        }).bounds(x + 168, y + row * 3, 156, 20).build());

        // Row 4: Undo & Clear All (2-click confirm)
        addRenderableWidget(Button.builder(Component.literal("Undo Poin Terakhir"), b -> {
            confirmClearAll = false;
            if (state.undoLastPoint(mc.level)) {
                selectedPointIndex = state.getPoints().size() - 1;
                statusFeedback = "§ePoin terakhir dihapus.";
                rebuildWidgets();
            }
        }).bounds(x, y + row * 4, 160, 20).build()).active = count > 0;

        String clearText = confirmClearAll ? "§c§lKlik Lagi: Yakin Hapus?" : "§cHapus Semua Poin";
        addRenderableWidget(Button.builder(Component.literal(clearText), b -> {
            if (!confirmClearAll) {
                confirmClearAll = true;
                statusFeedback = "§cKlik tombol sekali lagi untuk menghapus semua.";
                rebuildWidgets();
            } else {
                confirmClearAll = false;
                state.clearPoints();
                selectedPointIndex = -1;
                statusFeedback = "§eSemua poin & hologram dibersihkan.";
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

        addRenderableWidget(Button.builder(Component.literal("§aSimpan Preset"), b -> {
            String targetName = presetNameDraft.trim().isEmpty() ? "preset_" + (cachedPresets.size() + 1) : presetNameDraft;
            String clean = PathState.sanitizePresetName(targetName);
            if (clean.isEmpty()) {
                statusFeedback = "§cNama preset hanya boleh huruf/angka/_/-";
            } else if (state.savePreset(clean)) {
                presetNameDraft = clean;
                confirmDeletePreset = null;
                statusFeedback = "§aPreset '" + clean + "' disimpan!";
                rebuildWidgets();
            } else {
                statusFeedback = "§cGagal menyimpan preset.";
            }
        }).bounds(x + 216, y, 108, 20).build());

        // Rows 1-3: 3 Preset Slots per page
        int startIdx = presetPage * PRESETS_PER_PAGE;
        for (int i = 0; i < PRESETS_PER_PAGE; i++) {
            int idx = startIdx + i;
            if (idx >= cachedPresets.size()) break;
            PathState.PresetInfo info = cachedPresets.get(idx);
            int rowY = y + 26 + i * 24;

            String summary = String.format("%s §7(%s, %dp)", info.name(), info.modeName(), info.pointCount());
            addRenderableWidget(Button.builder(Component.literal(summary), b -> {
                presetNameDraft = info.name();
                rebuildWidgets();
            }).bounds(x, rowY, 204, 20).build());

            addRenderableWidget(Button.builder(Component.literal("§bMuat"), b -> {
                confirmDeletePreset = null;
                if (state.loadPreset(info.name(), mc.level)) {
                    selectedPointIndex = state.getPoints().size() - 1;
                    statusFeedback = "§aPreset '" + info.name() + "' dimuat!";
                    rebuildWidgets();
                } else {
                    statusFeedback = "§cGagal memuat preset.";
                }
            }).bounds(x + 208, rowY, 54, 20).build());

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

        // Main dark translucent card (rendered after vanilla blur, before buttons)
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
        graphics.text(this.font, Component.literal("§lPathGenerator §7v7"), px + 10, py + 9, 0xFF26D9FF, true);

        // Live Info Strip (compact to always fit inside 324px)
        int visible = state.countVisibleBlocks(Minecraft.getInstance().level);
        String stackText = PathState.formatBlocksWithStacks(visible);
        String infoLine = String.format("%s | Poin: %d | Sisa: %s%s",
                state.getMode().getDisplayName(),
                state.getPoints().size(),
                stackText,
                state.isTruncated() ? " §c(MAX)" : "");
        graphics.centeredText(this.font, Component.literal(infoLine), px + PANEL_W / 2, py + 29, 0xFFD8E6FF);

        // Tab-specific field labels
        int innerX = px + 10;
        int contentY = py + 68;
        int row = 24;

        switch (activeTab) {
            case BENTUK -> {
                graphics.text(this.font, Component.literal("Lebar (1-25)"), innerX, contentY + row + 6, 0xFFBFD4EE, true);
                graphics.text(this.font, Component.literal("Tinggi (1-32)"), innerX, contentY + row * 2 + 6, 0xFFBFD4EE, true);
                String curveLbl = state.getMode() == ShapeMode.ARCH ? "Tinggi Arch" : "Lengkung";
                int curveCol = state.getMode().supportsCurveOffset() ? 0xFFBFD4EE : 0xFF667488;
                graphics.text(this.font, Component.literal(curveLbl), innerX, contentY + row * 3 + 6, curveCol, true);
                int natCol = state.getMode() == ShapeMode.NATURAL_PATH ? 0xFFBFD4EE : 0xFF667488;
                graphics.text(this.font, Component.literal("Acak Natural"), innerX, contentY + row * 4 + 6, natCol, true);
            }
            case TAMPILAN -> {
                graphics.text(this.font, Component.literal("Transparansi"), innerX, contentY + row * 3 + 6, 0xFFBFD4EE, true);
                graphics.text(this.font, Component.literal("Jarak Render"), innerX, contentY + row * 4 + 6, 0xFFBFD4EE, true);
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
                : "§7Gold Nugget: Shift+Kiri P1 | Shift+Kanan +Poin";
        graphics.text(this.font, Component.literal(footerMsg), px + 10, py + PANEL_H - 19, 0xFFFFFFFF, true);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(this.parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
