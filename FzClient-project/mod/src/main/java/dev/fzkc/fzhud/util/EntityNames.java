package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.IChatComponent;

import java.util.Iterator;
import java.util.List;

/**
 * The name above an entity without building it anew every frame. The game makes a chat component with a hover text (the
 * entity written out as NBT) and its id as text for each of them in every frame, only to take the plain text out of it
 * again: several microseconds and 7 KB of garbage per name, a thousand times per frame in a full lobby. The text is the
 * same. Armor stands (the lines of holograms) are part of Performance → "ホログラムを軽く描く", players (their name is
 * asked for once a tick) of "文字の描画を使い回す".
 */
public final class EntityNames {
    private EntityNames() {}

    /** The component the game would have made, as far as drawing asks for it: its text with the colour codes. */
    public static final class Name implements IChatComponent {
        /** Armor stands: the name this was made from. */
        final String name;
        /** The tick this was made in. */
        final int tick;
        private final IChatComponent text;
        private final String formatted;

        Name(String name, int tick, IChatComponent text) {
            this.name = name;
            this.tick = tick;
            this.text = text;
            formatted = text.getFormattedText();
        }

        @Override public String getFormattedText() { return formatted; }
        @Override public String getUnformattedText() { return text.getUnformattedText(); }
        @Override public String getUnformattedTextForChat() { return text.getUnformattedTextForChat(); }
        @Override public ChatStyle getChatStyle() { return text.getChatStyle(); }
        @Override public IChatComponent setChatStyle(ChatStyle style) { return text.createCopy().setChatStyle(style); }
        @Override public IChatComponent appendText(String t) { return text.createCopy().appendText(t); }
        @Override public IChatComponent appendSibling(IChatComponent c) { return text.createCopy().appendSibling(c); }
        @Override public List<IChatComponent> getSiblings() { return text.getSiblings(); }
        @Override public IChatComponent createCopy() { return text.createCopy(); }
        @Override public Iterator<IChatComponent> iterator() { return text.iterator(); }
    }

    /** Where an entity keeps its last name (mixin/MixinEntityArmorStand, MixinAbstractClientPlayer). */
    public interface Holder {
        Name fzhud$name();

        void fzhud$name(Name n);
    }

    public static IChatComponent of(EntityLivingBase entity) {
        if (!(entity instanceof Holder) || !Modules.optimize.enabled) return entity.getDisplayName();
        Holder h = (Holder) entity;
        if (entity.getClass() == EntityArmorStand.class) {
            if (!Modules.optHolograms.get()) return entity.getDisplayName();
            String now = entity.getName();
            Name n = h.fzhud$name();
            // (after 2 to 4 seconds anew, each at another time: another mod may have a say in what is shown)
            if (n == null || !n.name.equals(now) || Stamp.ticks - n.tick > 40 + (entity.getEntityId() & 31)) {
                h.fzhud$name(n = new Name(now, Stamp.ticks, entity.getDisplayName()));
            }
            return n;
        }
        if (!(entity instanceof AbstractClientPlayer) || !Modules.optFont.get()) return entity.getDisplayName();
        Name n = h.fzhud$name();
        if (n == null || n.tick != Stamp.ticks) h.fzhud$name(n = new Name(null, Stamp.ticks, entity.getDisplayName()));
        return n;
    }
}
