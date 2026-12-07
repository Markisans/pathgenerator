package name.modid;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class PathGeneratorScreen extends Screen {
    private final PathState state;
    private String statusFeedback = "";

    public PathGeneratorScreen(PathState state) {
        super(Component.literal("PathGenerator - Hologram Builder"));
        this.state = state;
    }

    @Override
    protected void init() {
        super.init();
        rebuildWidgets();
    }

    @Override
    protected void rebuildWidgets() {
        clearWidgets();
        Minecraft mc = Minecraft.getInstance();
        int cx = this.width / 2;
        int top = Math.max(30, this.height / 2 - 108);
        int row = 24;

        // Row 0: Toggle ON/OFF & Shape Mode
        addRenderableWidget(Button.builder(
                Component.literal("Status Mod: " + (state.isEnabled() ? "§aON" : "§cOFF")),
                b -> {
                    state.toggleEnabled();
                    rebuildWidgets();
                }).bounds(cx - 155, top, 150, 20).build());

        addRenderableWidget(Button.builder(
                Component.literal("Bentuk: §b" + state.getMode().getDisplayName()),
                b -> {
                    state.setMode(state.getMode().next(), mc.level);
                    rebuildWidgets();
                }).bounds(cx + 5, top, 150, 20).build());

        // Row 1: Width control & Curve Bend control
        addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            state.setWidth(state.getWidth() - 1, mc.level);
            rebuildWidgets();
        }).bounds(cx - 155, top + row, 24, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Lebar: " + state.getWidth()), b -> {})
                .bounds(cx - 129, top + row, 98, 20).build()).active = false;

        addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            state.setWidth(state.getWidth() + 1, mc.level);
            rebuildWidgets();
        }).bounds(cx - 29, top + row, 24, 20).build());

        addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            state.setCurveOffset(state.getCurveOffset() - 1, mc.level);
            rebuildWidgets();
        }).bounds(cx + 5, top + row, 24, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Lengkung: " + state.getCurveOffset()), b -> {})
                .bounds(cx + 31, top + row, 98, 20).build()).active = false;

        addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            state.setCurveOffset(state.getCurveOffset() + 1, mc.level);
            rebuildWidgets();
        }).bounds(cx + 131, top + row, 24, 20).build());

        // Row 2: Natural Roughness & Re-roll Seed
        addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            state.setNaturalRoughness(state.getNaturalRoughness() - 10, mc.level);
            rebuildWidgets();
        }).bounds(cx - 155, top + row * 2, 24, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Natural: " + state.getNaturalRoughness() + "%"), b -> {})
                .bounds(cx - 129, top + row * 2, 98, 20).build()).active = false;

        addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            state.setNaturalRoughness(state.getNaturalRoughness() + 10, mc.level);
            rebuildWidgets();
        }).bounds(cx - 29, top + row * 2, 24, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Acak Pola Natural (Seed)"), b -> {
            state.rerollSeed(mc.level);
            statusFeedback = "Pola natural diacak ulang.";
            rebuildWidgets();
        }).bounds(cx + 5, top + row * 2, 150, 20).build());

        // Row 3: Placement Mode (On Top of Ground vs Replace Ground) & Follow Terrain
        addRenderableWidget(Button.builder(
                Component.literal("Posisi: " + (state.isBuildAboveGround() ? "§eDi Atas Tanah" : "§bGanti Tanah")),
                b -> {
                    state.toggleBuildAboveGround(mc.level);
                    rebuildWidgets();
                }).bounds(cx - 155, top + row * 3, 150, 20).build());

        addRenderableWidget(Button.builder(
                Component.literal("Ikuti Tanah: " + (state.isFollowTerrain() ? "§aON" : "§7OFF")),
                b -> {
                    state.toggleFollowTerrain(mc.level);
                    rebuildWidgets();
                }).bounds(cx + 5, top + row * 3, 150, 20).build());

        // Row 4: Fill Mode & Auto-Hide
        addRenderableWidget(Button.builder(
                Component.literal("Isian: " + (state.isFilled() ? "§ePenuh" : "§bKosong")),
                b -> {
                    state.toggleFilled(mc.level);
                    rebuildWidgets();
                }).bounds(cx - 155, top + row * 4, 150, 20).build());

        addRenderableWidget(Button.builder(
                Component.literal("Auto-Hide: " + (state.isHidePlacedBlocks() ? "§aON" : "§7OFF")),
                b -> {
                    state.toggleHidePlacedBlocks();
                    rebuildWidgets();
                }).bounds(cx + 5, top + row * 4, 150, 20).build());

        // Row 5: Color & Undo/Clear
        addRenderableWidget(Button.builder(
                Component.literal("Warna: " + state.getColor().displayName),
                b -> {
                    state.nextColor();
                    rebuildWidgets();
                }).bounds(cx - 155, top + row * 5, 150, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Undo Poin"), b -> {
            state.undoLastPoint(mc.level);
            statusFeedback = "Poin terakhir dihapus.";
            rebuildWidgets();
        }).bounds(cx + 5, top + row * 5, 72, 20).build());

        addRenderableWidget(Button.builder(Component.literal("§cHapus Semua"), b -> {
            state.clearPoints();
            statusFeedback = "Semua poin & hologram dibersihkan.";
            rebuildWidgets();
        }).bounds(cx + 82, top + row * 5, 73, 20).build());

        // Row 6: Save/Load Preset & Close
        addRenderableWidget(Button.builder(Component.literal("Simpan Preset"), b -> {
            statusFeedback = state.savePreset() ? "§aPreset disimpan!" : "§cGagal menyimpan preset.";
        }).bounds(cx - 155, top + row * 6 + 4, 72, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Muat Preset"), b -> {
            statusFeedback = state.loadPreset(mc.level) ? "§aPreset dimuat!" : "§cPreset belum ada.";
            rebuildWidgets();
        }).bounds(cx - 78, top + row * 6 + 4, 73, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Tutup"), b -> onClose())
                .bounds(cx + 5, top + row * 6 + 4, 150, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int cx = this.width / 2;
        int top = Math.max(30, this.height / 2 - 108);

        graphics.centeredText(this.font, this.title, cx, top - 22, 0xFF26D9FF);
        String info = String.format("Poin: %d  |  Blok: %d  |  Gold Nugget: Sneak+Kiri (P1), Sneak+Kanan (+Poin)",
                state.getPoints().size(), state.countVisibleBlocks(Minecraft.getInstance().level));
        graphics.centeredText(this.font, Component.literal(info), cx, top - 11, 0xFFCCCCCC);

        if (!statusFeedback.isEmpty()) {
            graphics.centeredText(this.font, Component.literal(statusFeedback), cx, top + 24 * 7 + 8, 0xFFFFFFFF);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
