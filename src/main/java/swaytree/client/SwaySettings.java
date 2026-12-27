package swaytree.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;

/** config/swaytree/settings.json */
public class SwaySettings {
    public static final Path FOLDER = FabricLoader.getInstance().getConfigDir().resolve("swaytree");
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FOLDER.resolve("settings.json");

    /** Blocks within which trees are animated. The sway fades out over the last quarter. */
    @SerializedName("animation_range") public int range = 96;
    /** Beyond this many blocks, leaf faces hidden inside the canopy are skipped to save time. */
    /** Within this many blocks, trees are drawn in full detail. */
    @SerializedName("full_detail_range") public int detailRange = 16;
    /** Within this many blocks, trees are drawn in medium detail. Beyond it, and in shadows, in the least detail. */
    @SerializedName("medium_detail_range") public int mediumRange = 48;
    /** Leaves out leaf faces deep in hollows of the canopy on distant trees and in shadows. */
    @SerializedName("simple_distant_trees") public boolean simpleDistant = true;
    @SerializedName("max_animated_trees") public int maxTrees = 300;
    /** No more trees are animated once this many vertices are in use. */
    @SerializedName("max_vertices") public int maxVertices = 3_000_000;
    /** Fewer trees are animated while the frame rate is below this. 0 turns it off. */
    @SerializedName("min_fps") public int minFps = 60;

    public Wind wind = new Wind();
    public Map<String, Sway> presets = new LinkedHashMap<>();
    /** Tree type number to its settings. */
    public Map<String, Tree> trees = new LinkedHashMap<>();

    public static class Wind {
        public float strength = 1f;
        public float speed = 1f;
        @SerializedName("direction_degrees") public float direction = 30f;
        public float gusts = 0.6f;
        /** How much the direction wanders and how differently each tree moves. */
        public float variation = 0.6f;
        /** The wind never drops below this share of its strength, so trees never stop completely. */
        public float minimum = 0.4f;
    }

    public static class Sway {
        @SerializedName("trunk_sway") public float trunkSway;
        @SerializedName("trunk_speed") public float trunkSpeed;
        @SerializedName("branch_sway") public float branchSway;
        @SerializedName("branch_speed") public float branchSpeed = 1f;
        @SerializedName("leaf_flutter") public float leafFlutter;
        @SerializedName("leaf_speed") public float leafSpeed = 1f;

        public Sway() {}

        Sway(float trunkSway, float trunkSpeed, float branchSway, float leafFlutter) {
            this.trunkSway = trunkSway;
            this.trunkSpeed = trunkSpeed;
            this.branchSway = branchSway;
            this.leafFlutter = leafFlutter;
        }
    }

    public static class Tree {
        public String preset = "balanced";
        public JsonObject overrides = new JsonObject();

        public Tree() {}

        Tree(String preset) {
            this.preset = preset;
        }
    }

    private void fillDefaults() {
        presets.putIfAbsent("short_wide", new Sway(0.5f, 0.7f, 0.7f, 0.25f));
        presets.putIfAbsent("balanced", new Sway(1.2f, 0.6f, 0.9f, 0.3f));
        presets.putIfAbsent("tall_skinny", new Sway(2.2f, 0.45f, 0.9f, 0.25f));
        presets.putIfAbsent("willow", new Sway(0.9f, 0.5f, 1.5f, 0.5f));
        if (trees.isEmpty()) {
            trees.put("12", new Tree("balanced"));
            trees.put("37", new Tree("tall_skinny"));
        }
    }

    public Sway swayFor(int type) {
        return swayFor(trees.getOrDefault(Integer.toString(type), new Tree()));
    }

    /** Keeps only the values that differ from the preset, so later changes to the preset still apply. */
    public Tree treeFrom(String preset, Sway sway) {
        Tree tree = new Tree(preset);
        JsonObject base = GSON.toJsonTree(swayFor(tree)).getAsJsonObject();
        GSON.toJsonTree(sway).getAsJsonObject().entrySet().forEach(e -> {
            if (!e.getValue().equals(base.get(e.getKey()))) {
                tree.overrides.add(e.getKey(), e.getValue());
            }
        });
        return tree;
    }

    /** The preset with the tree's overrides on top. */
    public Sway swayFor(Tree tree) {
        Sway preset = presets.getOrDefault(tree.preset, presets.get("balanced"));
        JsonObject merged = GSON.toJsonTree(preset).getAsJsonObject();
        if (tree.overrides != null) {
            tree.overrides.entrySet().forEach(e -> merged.add(e.getKey(), e.getValue()));
        }
        return GSON.fromJson(merged, Sway.class);
    }

    public void save() throws IOException {
        try (Writer out = Files.newBufferedWriter(FILE)) {
            GSON.toJson(this, out);
        }
    }

    /** Throws if the file can't be read, so a typo never wipes someone's settings. */
    public static SwaySettings load() throws IOException, JsonParseException {
        Files.createDirectories(FOLDER);
        SwaySettings settings = null;
        if (Files.exists(FILE)) {
            try (Reader in = Files.newBufferedReader(FILE)) {
                settings = GSON.fromJson(in, SwaySettings.class);
            }
        }
        if (settings == null) {
            settings = new SwaySettings();
            settings.fillDefaults();
            settings.save();
        }
        settings.fillDefaults();
        settings.range = Math.max(16, Math.min(512, settings.range));
        for (String type : settings.trees.keySet()) {
            settings.swayFor(Integer.parseInt(type));
        }
        return settings;
    }
}
