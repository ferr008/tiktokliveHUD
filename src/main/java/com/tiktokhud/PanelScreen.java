package com.tiktokhud;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

abstract class PanelScreen extends Screen {
    protected final Screen parent;
    private record Label(String text, int x, int y, int color) {}
    private final List<Label> labels = new ArrayList<>();

    PanelScreen(String title, Screen parent) {
        super(Component.literal(title));
        this.parent = parent;
    }

    @Override
    public void onClose() {
        TikTokHudMod.saveConfig();
        this.minecraft.gui.setScreen(parent);
    }

    @Override
    protected void init() {
        labels.clear();
        build();
        btn(width / 2 - 50, height - 26, 100, "Selesai", this::onClose);
    }

    protected abstract void build();

    protected int left() { return width / 2 - 150; }

    protected void label(String text, int x, int y) { labels.add(new Label(text, x, y, 0xFFCCCCCC)); }

    protected Button btn(int x, int y, int w, String text, Runnable r) {
        Button b = Button.builder(Component.literal(text), bt -> r.run()).bounds(x, y, w, 20).build();
        addRenderableWidget(b);
        return b;
    }

    protected EditBox box(int x, int y, int w, String value, int max, Consumer<String> onChange) {
        EditBox b = new EditBox(this.font, x, y, w, 18, Component.empty());
        b.setMaxLength(max);
        b.setValue(value == null ? "" : value);
        b.setResponder(onChange);
        addRenderableWidget(b);
        return b;
    }

    protected EditBox intBox(int x, int y, int w, int value, int min, int max, IntConsumer set) {
        return box(x, y, w, Integer.toString(value), 6, v -> {
            try { set.accept(Math.max(min, Math.min(max, Integer.parseInt(v.trim())))); } catch (Exception ignored) {}
        });
    }

    protected EditBox floatBox(int x, int y, int w, float value, float min, float max, Consumer<Float> set) {
        return box(x, y, w, Float.toString(value), 6, v -> {
            try { set.accept(Math.max(min, Math.min(max, Float.parseFloat(v.trim().replace(',', '.'))))); } catch (Exception ignored) {}
        });
    }

    protected Slider slider(int x, int y, int w, String label, double min, double max, double step,
                            double value, Consumer<Double> set) {
        Slider sl = new Slider(x, y, w, label, min, max, step, value, set);
        addRenderableWidget(sl);
        return sl;
    }

    protected void toggle(int x, int y, int w, String name, BooleanSupplier get, Consumer<Boolean> set) {
        Button[] h = new Button[1];
        h[0] = btn(x, y, w, name + ": " + (get.getAsBoolean() ? "ON" : "OFF"), () -> {
            set.accept(!get.getAsBoolean());
            h[0].setMessage(Component.literal(name + ": " + (get.getAsBoolean() ? "ON" : "OFF")));
        });
    }

    protected void cycle(int x, int y, int w, String name, Supplier<String> get, Consumer<String> set, String a, String b) {
        Button[] h = new Button[1];
        h[0] = btn(x, y, w, name + ": " + get.get(), () -> {
            set.accept(get.get().equals(a) ? b : a);
            h[0].setMessage(Component.literal(name + ": " + get.get()));
        });
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        g.text(this.font, this.title, width / 2 - font.width(this.title) / 2, 10, 0xFFFFFFFF, true);
        for (Label l : labels) g.text(this.font, l.text(), l.x(), l.y(), l.color(), false);
        extra(g);
    }

    protected void extra(GuiGraphicsExtractor g) {}
}
