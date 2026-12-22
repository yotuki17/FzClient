package dev.fzkc.fzhud.config;

import java.util.ArrayList;
import java.util.List;

/** A toggleable feature with its own settings page. HUD elements are modules too. */
public class Module {
    public enum Category {
        HUD("HUD"), PVP("PvP"), VISUAL("Visual"), SERVER("Server"), HYPIXEL("Hypixel"), UTILITY("Utility"),
        /** Added last so the menu tab numbers of the others stay the same. */
        CHAT("Chat");

        public final String label;

        Category(String label) { this.label = label; }
    }

    public final String id;
    public final String name;
    public final Category category;
    public final String description;
    public final boolean defaultEnabled;
    public boolean enabled;
    /** False for pages that only hold settings (language, chroma): no ON/OFF switch, always on. */
    public boolean toggleable = true;
    public final List<Setting> settings = new ArrayList<>();
    /**
     * Extra words the menu search also finds this module by (old names, the names other clients use). Never drawn
     * and never translated.
     */
    public String[] keywords = new String[0];

    public Module(String id, String name, Category category, String description, boolean defaultEnabled) {
        this.id = id;
        this.name = name;
        this.category = category;
        this.description = description;
        this.defaultEnabled = defaultEnabled;
        this.enabled = defaultEnabled;
    }

    /** Marks this as a settings-only page (no ON/OFF switch). */
    public Module alwaysOn() {
        toggleable = false;
        enabled = true;
        return this;
    }

    /** Sets the search keywords (see {@link #keywords}). */
    public Module keywords(String... words) {
        keywords = words == null ? new String[0] : words;
        return this;
    }

    /** Keywords that stand for one setting (an old module now living on a later page): the search opens that page. */
    private final java.util.Map<String, Setting> keywordTargets = new java.util.LinkedHashMap<String, Setting>();

    /** A keyword that means one setting of this module (see {@link #keywordTarget}). */
    public Module keywordFor(String word, Setting target) {
        keywordTargets.put(word.toLowerCase(), target);
        return this;
    }

    /** The setting a matching keyword stands for, or null. */
    public Setting keywordTarget(String lowerQuery) {
        for (java.util.Map.Entry<String, Setting> e : keywordTargets.entrySet()) if (e.getKey().contains(lowerQuery)) return e.getValue();
        return null;
    }

    /** Whether one of the search keywords contains the (lower case) search text. */
    public boolean keywordHit(String lowerQuery) {
        for (String k : keywords) if (k.toLowerCase().contains(lowerQuery)) return true;
        return false;
    }

    public <T extends Setting> T add(T s) {
        settings.add(s);
        return s;
    }

    public void resetSettings() {
        for (Setting s : settings) s.reset();
    }
}
