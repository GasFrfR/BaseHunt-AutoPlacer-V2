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
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public final class BaseHuntAutoPlacer extends JavaPlugin {
    private final Random random = new Random();
    private BukkitTask placementTask;
    private int remaining;
    private int radius;
    private List<File> schematics = new ArrayList<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getLogger().info("BaseHuntAutoPlacer enabled. Use /stashgen status.");
    }

    @Override
    public void onDisable() {
        stopPlacement();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("stashgen")) return false;

        if (args.length == 0 || args[0].equalsIgnoreCase("status")) {
            sender.sendMessage("§eBaseHunt AutoPlacer: " +
                    (placementTask == null ? "§cStopped" : "§aRunning") +
                    "§e. Remaining this run: §f" + remaining);
            return true;
        }

        if (args[0].equalsIgnoreCase("stop")) {
            stopPlacement();
            sender.sendMessage("§cAutomatic placement stopped.");
            return true;
        }

        if (args[0].equalsIgnoreCase("start")) {
            if (placementTask != null) {
                sender.sendMessage("§cPlacement is already running. Use /stashgen stop first.");
                return true;
            }
            int count = 20;
            radius = getConfig().getInt("default-radius", 2500);
            try {
                if (args.length >= 2) count = Integer.parseInt(args[1]);
                if (args.length >= 3) radius = Integer.parseInt(args[2]);
            } catch (NumberFormatException exception) {
                sender.sendMessage("§cUsage: /stashgen start [count] [radius]");
                return true;
            }
            int max = getConfig().getInt("maximum-structures-per-run", 100);
            remaining = Math.max(1, Math.min(count, max));
            radius = Math.max(100, radius);
            schematics = findSchematics();
            if (schematics.isEmpty()) {
                sender.sendMessage("§cNo .schem files found in plugins/WorldEdit/schematics.");
                return true;
            }
            sender.sendMessage("§aStarting placement of " + remaining + " structures. Found " +
                    schematics.size() + " schematics.");
            long delay = Math.max(20, getConfig().getLong("paste-delay-ticks", 100));
            placementTask = Bukkit.getScheduler().runTaskTimer(this, () -> placeOne(sender), 1L, delay);
            return true;
        }

        sender.sendMessage("§eUsage: /stashgen <start [count] [radius]|stop|status>");
        return true;
    }

    private void placeOne(CommandSender sender) {
        if (remaining <= 0) {
            stopPlacement();
            sender.sendMessage("§aFinished placing requested structures.");
            return;
        }

        World world = Bukkit.getWorlds().get(0);
        File schematicFile = schematics.get(random.nextInt(schematics.size()));
        try {
            Clipboard clipboard = loadClipboard(schematicFile);
            BlockVector3 min = clipboard.getRegion().getMinimumPoint();
            BlockVector3 max = clipboard.getRegion().getMaximumPoint();
            int width = max.getX() - min.getX() + 1;
            int height = max.getY() - min.getY() + 1;
            int depth = max.getZ() - min.getZ() + 1;

            if (width > getConfig().getInt("maximum-schematic-width", 48)
                    || depth > getConfig().getInt("maximum-schematic-depth", 48)) {
                getLogger().warning("Skipped oversized schematic: " + schematicFile.getName());
                remaining--;
                return;
            }

            int x;
            int z;
            int safeRadius = getConfig().getInt("spawn-safe-radius", 350);
            do {
                x = random.nextInt(radius * 2 + 1) - radius;
                z = random.nextInt(radius * 2 + 1) - radius;
            } while ((long) x * x + (long) z * z < (long) safeRadius * safeRadius);

            int y = findSurfaceY(world, x, z);
            if (y == Integer.MIN_VALUE || y + height >= world.getMaxHeight()) {
                getLogger().warning("No safe surface found for " + schematicFile.getName());
                remaining--;
                return;
            }

            Location pasteLocation = new Location(world, x, y + 1, z);
            try (EditSession editSession = WorldEdit.getInstance()
                    .newEditSession(BukkitAdapter.adapt(world))) {
                Operation operation = new ClipboardHolder(clipboard)
                        .createPaste(editSession)
                        .to(BlockVector3.at(x, y + 1, z))
                        .ignoreAirBlocks(false)
                        .build();
                Operations.complete(operation);
            }

            remaining--;
            sender.sendMessage("§aPlaced §f" + schematicFile.getName() + " §aat " +
                    x + ", " + (y + 1) + ", " + z + ". Remaining: " + remaining);
        } catch (Exception exception) {
            getLogger().severe("Could not paste " + schematicFile.getName() + ": " + exception.getMessage());
            remaining--;
        }
    }

    private int findSurfaceY(World world, int x, int z) {
        int highest = world.getHighestBlockYAt(x, z);
        for (int y = highest; y > world.getMinHeight(); y--) {
            Material type = world.getBlockAt(x, y, z).getType();
            if (type == Material.WATER || type == Material.LAVA) return Integer.MIN_VALUE;
            if (!type.isAir() && type != Material.WATER && type != Material.LAVA) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    private Clipboard loadClipboard(File file) throws IOException {
        ClipboardFormat format = ClipboardFormats.findByFile(file);
        if (format == null) throw new IOException("Unknown schematic format");
        try (FileInputStream input = new FileInputStream(file);
             ClipboardReader reader = format.getReader(input)) {
            return reader.read();
        }
    }

    private List<File> findSchematics() {
        File folder = new File("plugins/WorldEdit/schematics");
        List<File> found = new ArrayList<>();
        collectSchematics(folder, found);
        Collections.sort(found);
        return found;
    }

    private void collectSchematics(File folder, List<File> found) {
        if (!folder.exists() || !folder.isDirectory()) return;
        File[] entries = folder.listFiles();
        if (entries == null) return;
        for (File entry : entries) {
            if (entry.isDirectory()) {
                collectSchematics(entry, found);
            } else if (entry.getName().toLowerCase().endsWith(".schem")) {
                found.add(entry);
            }
        }
    }

    private void stopPlacement() {
        if (placementTask != null) {
            placementTask.cancel();
            placementTask = null;
        }
    }
}
