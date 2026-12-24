package swaytree.client.gui;

import java.util.Locale;
import java.util.function.DoubleConsumer;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** A slider over a range of numbers, moving in fixed steps. */
final class ValueSlider extends AbstractSliderButton {
    private final String label;
    private final String unit;
    private final double min;
    private final double max;
    private final double step;
    private final DoubleConsumer onChange;

    ValueSlider(int x, int y, int width, String label, String unit, double min, double max, double step,
                double initial, DoubleConsumer onChange) {
        super(x, y, width, 20, Component.empty(), Mth.clamp((initial - min) / (max - min), 0, 1));
        this.label = label;
        this.unit = unit;
        this.min = min;
        this.max = max;
        this.step = step;
        this.onChange = onChange;
        updateMessage();
    }

    private double number() {
        return Math.round((min + value * (max - min)) / step) * step;
    }

    @Override
    protected void updateMessage() {
        String text = step >= 1 ? Long.toString(Math.round(number())) : String.format(Locale.ROOT, "%.2f", number());
        setMessage(Component.literal(label + ": " + text + unit));
    }

    @Override
    protected void applyValue() {
        onChange.accept(number());
    }
}
