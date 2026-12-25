package com.basehunt.autoplacer;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.function.operation.Operation;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.session.ClipboardHolder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class BaseHuntAutoPlacer extends JavaPlugin {

    private final Random random = new Random();
    private final List<Placed> placed = new ArrayList<>();

    private BukkitTask placementTask;
    private int remaining;
    private int radius;
    private List<File> schematics = new ArrayList<>();
    private File placementsFile;

    private static final int MIN_SPACING = 50;
    private static final int MAX_SPACING = 75;
    private static final int MAX_LOCATION_ATTEMPTS = 250;

    private static final int MAX_SCHEMATIC_WIDTH = 128;
    private static final int MAX_SCHEMATIC_DEPTH = 128;

    private static final class Placed {
        final String world;
        final double centerX;
        final double centerZ;
        final int width;
        final int depth;

        Placed(String world, double centerX, double centerZ,
               int width, int depth) {
            this.world = world;
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.width = width;
            this.depth = depth;
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();

        placementsFile = new File(getDataFolder(), "placements.yml");
        loadPlacements();

        getLogger().info("BaseHuntAutoPlacer enabled. Loaded "
                + placed.size() + " saved placement records.");
    }

    @Override
    public void onDisable() {
        stopPlacement();
        savePlacements();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command,
                             String label, String[] args) {

        if (!command.getName().equalsIgnoreCase("stashgen")) {
            return false;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("status")) {
            sender.sendMessage("§eBaseHunt AutoPlacer: "
                    + (placementTask == null ? "§cStopped" : "§aRunning")
                    + "§e. Remaining this run: §f" + remaining
                    + "§e. Saved placements: §f" + placed.size());
            return true;
        }

        if (args[0].equalsIgnoreCase("stop")) {
            stopPlacement();
            sender.sendMessage("§cAutomatic placement stopped.");
            return true;
        }

        if (args[0].equalsIgnoreCase("start")) {

            if (placementTask != null) {
                sender.sendMessage("§cPlacement is already running.");
                return true;
            }

            int count = 20;
            radius = getConfig().getInt("default-radius", 2500);

            try {
                if (args.length >= 2) {
                    count = Integer.parseInt(args[1]);
                }

                if (args.length >= 3) {
                    radius = Integer.parseInt(args[2]);
                }

            } catch (NumberFormatException exception) {
                sender.sendMessage("§cUsage: /stashgen start [count] [radius]");
                return true;
            }

            int max = getConfig().getInt(
                    "maximum-structures-per-run", 100);

            remaining = Math.max(1, Math.min(count, max));
            radius = Math.max(100, radius);

            schematics = findSchematics();

            if (schematics.isEmpty()) {
                sender.sendMessage("§cNo .schem files found!");
                return true;
            }

            sender.sendMessage("§aStarting placement of "
                    + remaining + " structures.");

            sender.sendMessage("§aFound " + schematics.size()
                    + " schematics.");

            sender.sendMessage("§aSpacing target: 50-75 blocks.");

            long delay = Math.max(
                    20,
                    getConfig().getLong("paste-delay-ticks", 100)
            );

            placementTask = Bukkit.getScheduler().runTaskTimer(
                    this,
                    () -> placeOne(sender),
                    1L,
                    delay
            );

            return true;
        }

        sender.sendMessage(
                "§eUsage: /stashgen <start [count] [radius]|stop|status>"
        );

        return true;
    }

    private void placeOne(CommandSender sender) {

        if (remaining <= 0) {
            stopPlacement();
            sender.sendMessage("§aFinished placing structures.");
            return;
        }

        if (Bukkit.getWorlds().isEmpty()) {
            stopPlacement();
            sender.sendMessage("§cNo loaded world found.");
            return;
        }

        World world = Bukkit.getWorlds().get(0);

        File schematicFile =
                schematics.get(random.nextInt(schematics.size()));

        try {

            Clipboard clipboard = loadClipboard(schematicFile);

            BlockVector3 min =
                    clipboard.getRegion().getMinimumPoint();

            BlockVector3 max =
                    clipboard.getRegion().getMaximumPoint();

            int width = max.getX() - min.getX() + 1;
            int height = max.getY() - min.getY() + 1;
            int depth = max.getZ() - min.getZ() + 1;

            // Maximum schematic size: 128 x 128 blocks.
            if (width > MAX_SCHEMATIC_WIDTH
                    || depth > MAX_SCHEMATIC_DEPTH) {

                getLogger().warning(
                        "Skipped oversized schematic ("
                                + width + "x" + height + "x" + depth
                                + "): " + schematicFile.getName()
                );

                remaining--;
                return;
            }

            int[] candidate =
                    findCandidate(world, width, depth);

            if (candidate == null) {
                sender.sendMessage(
                        "§cCould not find a safe location for "
                                + schematicFile.getName()
                );

                remaining--;
                return;
            }

            int x = candidate[0];
            int z = candidate[1];

            int y = findSurfaceY(world, x, z);

            if (y == Integer.MIN_VALUE
                    || y + height >= world.getMaxHeight()) {

                sender.sendMessage(
                        "§cSkipped unsafe terrain for "
                                + schematicFile.getName()
                );

                remaining--;
                return;
            }

            try (EditSession editSession =
                         WorldEdit.getInstance().newEditSession(
                                 BukkitAdapter.adapt(world))) {

                Operation operation = new ClipboardHolder(clipboard)
                        .createPaste(editSession)
                        .to(BlockVector3.at(x, y + 1, z))
                        .ignoreAirBlocks(false)
                        .build();

                Operations.complete(operation);
            }

            placed.add(new Placed(
                    world.getName(),
                    x + width / 2.0,
                    z + depth / 2.0,
                    width,
                    depth
            ));

            savePlacements();

            remaining--;

            sender.sendMessage(
                    "§aPlaced §f" + schematicFile.getName()
                            + " §aat " + x + ", " + (y + 1) + ", " + z
                            + ". Remaining: " + remaining
            );

        } catch (Exception exception) {

            getLogger().severe(
                    "Could not paste " + schematicFile.getName()
                            + ": " + exception.getMessage()
            );

            remaining--;
        }
    }

    private int[] findCandidate(
            World world, int width, int depth) {

        int safeRadius =
                getConfig().getInt("spawn-safe-radius", 350);

        for (int attempt = 0;
             attempt < MAX_LOCATION_ATTEMPTS;
             attempt++) {

            int x;
            int z;

            if (placed.isEmpty()) {

                x = random.nextInt(radius * 2 + 1) - radius;
                z = random.nextInt(radius * 2 + 1) - radius;

            } else {

                Placed parent =
                        placed.get(random.nextInt(placed.size()));

                double angle =
                        random.nextDouble() * Math.PI * 2.0;

                double distance =
                        MIN_SPACING
                                + random.nextDouble()
                                * (MAX_SPACING - MIN_SPACING);

                x = (int) Math.round(
                        parent.centerX
                                + Math.cos(angle) * distance
                                - width / 2.0
                );

                z = (int) Math.round(
                        parent.centerZ
                                + Math.sin(angle) * distance
                                - depth / 2.0
                );
            }

            if ((long) x * x + (long) z * z
                    < (long) safeRadius * safeRadius) {
                continue;
            }

            if (Math.abs(x) > radius
                    || Math.abs(z) > radius) {
                continue;
            }

            double centerX = x + width / 2.0;
            double centerZ = z + depth / 2.0;

            boolean valid = true;

            for (Placed old : placed) {

                if (!old.world.equals(world.getName())) {
                    continue;
                }

                double distance = Math.hypot(
                        centerX - old.centerX,
                        centerZ - old.centerZ
                );

                if (distance < MIN_SPACING
                        || rectanglesOverlap(
                                centerX, centerZ, width, depth,
                                old.centerX, old.centerZ,
                                old.width, old.depth)) {

                    valid = false;
                    break;
                }
            }

            if (valid) {
                return new int[]{x, z};
            }
        }

        return null;
    }

    private boolean rectanglesOverlap(
            double ax, double az, int aw, int ad,
            double bx, double bz, int bw, int bd) {

        double aLeft = ax - aw / 2.0;
        double aRight = ax + aw / 2.0;
        double aTop = az - ad / 2.0;
        double aBottom = az + ad / 2.0;

        double bLeft = bx - bw / 2.0;
        double bRight = bx + bw / 2.0;
        double bTop = bz - bd / 2.0;
        double bBottom = bz + bd / 2.0;

        return aLeft < bRight
                && aRight > bLeft
                && aTop < bBottom
                && aBottom > bTop;
    }

    private int findSurfaceY(World world, int x, int z) {

        int highest = world.getHighestBlockYAt(x, z);

        for (int y = highest;
             y > world.getMinHeight();
             y--) {

            Material type =
                    world.getBlockAt(x, y, z).getType();

            if (type == Material.WATER
                    || type == Material.LAVA) {

                return Integer.MIN_VALUE;
            }

            if (!type.isAir()) {
                return y;
            }
        }

        return Integer.MIN_VALUE;
    }

    private Clipboard loadClipboard(File file)
            throws IOException {

        ClipboardFormat format =
                ClipboardFormats.findByFile(file);

        if (format == null) {
            throw new IOException("Unknown schematic format");
        }

        try (FileInputStream input =
                     new FileInputStream(file);
             ClipboardReader reader =
                     format.getReader(input)) {

            return reader.read();
        }
    }

    private List<File> findSchematics() {

        File folder =
                new File("plugins/WorldEdit/schematics");

        List<File> found = new ArrayList<>();

        collectSchematics(folder, found);

        Collections.sort(found);

        return found;
    }

    private void collectSchematics(
            File folder, List<File> found) {

        if (!folder.exists() || !folder.isDirectory()) {
            return;
        }

        File[] entries = folder.listFiles();

        if (entries == null) {
            return;
        }

        for (File entry : entries) {

            if (entry.isDirectory()) {

                collectSchematics(entry, found);

            } else if (entry.getName()
                    .toLowerCase().endsWith(".schem")) {

                found.add(entry);
            }
        }
    }

    private void loadPlacements() {

        placed.clear();

        if (placementsFile == null
                || !placementsFile.exists()) {
            return;
        }

        YamlConfiguration yaml =
                YamlConfiguration.loadConfiguration(placementsFile);

        for (Map<?, ?> row :
                yaml.getMapList("placements")) {

            Object worldObject = row.get("world");
            Object xObject = row.get("x");
            Object zObject = row.get("z");
            Object widthObject = row.get("width");
            Object depthObject = row.get("depth");

            if (worldObject == null
                    || !(xObject instanceof Number)
                    || !(zObject instanceof Number)
                    || !(widthObject instanceof Number)
                    || !(depthObject instanceof Number)) {
                continue;
            }

            placed.add(new Placed(
                    String.valueOf(worldObject),
                    ((Number) xObject).doubleValue(),
                    ((Number) zObject).doubleValue(),
                    ((Number) widthObject).intValue(),
                    ((Number) depthObject).intValue()
            ));
        }
    }

    private void savePlacements() {

        if (placementsFile == null) {
            return;
        }

        YamlConfiguration yaml =
                new YamlConfiguration();

        List<Map<String, Object>> rows =
                new ArrayList<>();

        for (Placed placement : placed) {

            Map<String, Object> row =
                    new HashMap<>();

            row.put("world", placement.world);
            row.put("x", placement.centerX);
            row.put("z", placement.centerZ);
            row.put("width", placement.width);
            row.put("depth", placement.depth);

            rows.add(row);
        }

        yaml.set("placements", rows);

        try {
            yaml.save(placementsFile);

        } catch (IOException exception) {

            getLogger().severe(
                    "Could not save placements.yml: "
                            + exception.getMessage()
            );
        }
    }

    private void stopPlacement() {

        if (placementTask != null) {
            placementTask.cancel();
            placementTask = null;
        }
    }
}
