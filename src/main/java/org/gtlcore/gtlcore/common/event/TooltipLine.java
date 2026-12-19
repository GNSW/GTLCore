package org.gtlcore.gtlcore.common.event;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.Unit;

import java.util.Optional;

/**
 * Read a tooltip exactly as Component.getString() does, reusing the original text
 * for single fragments and one buffer for styled or translated lines in this event.
 */
final class TooltipLine implements FormattedText.ContentConsumer<Unit> {

    private String first;
    private StringBuilder joined;

    void read(Component line) {
        first = "";
        if (joined != null) joined.setLength(0);
        line.visit(this);
    }

    @Override
    public Optional<Unit> accept(String text) {
        if (!text.isEmpty()) {
            if (first.isEmpty()) {
                first = text;
            } else {
                if (joined == null) joined = new StringBuilder();
                if (joined.isEmpty()) joined.append(first);
                joined.append(text);
            }
        }
        return Optional.empty();
    }

    boolean matches(String value) {
        return joined == null || joined.isEmpty() ? first.equals(value) : value.contentEquals(joined);
    }

    boolean contains(String value) {
        return joined == null || joined.isEmpty() ? first.contains(value) : joined.indexOf(value) >= 0;
    }

    String text() {
        return joined == null || joined.isEmpty() ? first : joined.toString();
    }
}
