package com.tiktokhud;

import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.function.Consumer;

/** Slider (scrollbar) bernilai min..max dengan step. */
final class Slider extends AbstractSliderButton {
    private final String label;
    private final double min, max, step;
    private final Consumer<Double> set;

    Slider(int x, int y, int w, String label, double min, double max, double step, double value, Consumer<Double> set) {
        super(x, y, w, 20, Component.empty(), (Math.max(min, Math.min(max, value)) - min) / (max - min));
        this.label = label;
        this.min = min;
        this.max = max;
        this.step = step;
        this.set = set;
        updateMessage();
    }

    private double current() {
        double v = min + (max - min) * this.value;
        if (step > 0) v = Math.round(v / step) * step;
        return Math.max(min, Math.min(max, v));
    }

    @Override
    protected void updateMessage() {
        if (label == null) return;
        double v = current();
        String t = step >= 1 ? Long.toString(Math.round(v)) : String.format(Locale.ROOT, "%.2f", v);
        setMessage(Component.literal(label + ": " + t));
    }

    @Override
    protected void applyValue() {
        set.accept(current());
    }
}
