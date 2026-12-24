package dev.fzkc.fzhud.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

public class ChoiceSetting extends Setting {
    public final String[] options;
    public final int def;
    public int index;
    /** The number of an option that is no longer in the list (-1: none), and the option that takes its place. */
    private int removed = -1, instead;

    public ChoiceSetting(String key, String label, int def, String... options) {
        super(key, label);
        this.options = options;
        this.def = def;
        this.index = def;
    }

    /**
     * For a list an option was taken out of: the options after it are still saved under the numbers they had (config
     * file and preset codes, which older versions read too), and a saved choice of the removed one becomes "instead"
     * (a place in the list as it is now).
     */
    public ChoiceSetting removed(int number, int instead) {
        this.removed = number;
        this.instead = instead;
        return this;
    }

    public int get() { return index; }

    /** The number the choice is saved under: its place in the list, or one more after a removed option. */
    public int saved() { return removed >= 0 && index >= removed ? index + 1 : index; }

    public String display() { return dev.fzkc.fzhud.util.Lang.t(options[index]); }

    public void next() { index = (index + 1) % options.length; }

    @Override public JsonElement save() { return new JsonPrimitive(saved()); }

    @Override
    public void load(JsonElement e) {
        try {
            int i = e.getAsInt();
            if (removed >= 0 && i >= removed) i = i == removed ? instead : i - 1;
            if (i >= 0 && i < options.length) index = i;
        } catch (Exception ignored) {}
    }

    @Override public void reset() { index = def; }
}
