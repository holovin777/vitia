package com.holovin.vitia;

import net.kyori.adventure.text.Component;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;

public final class VitiaPlugin extends JavaPlugin implements Listener {
    private Mannequin vitia;
    private WanderController wander;
    private Perception perception;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, () -> {
            if (isActive() && wander != null) wander.tick(vitia, perception);
        }, 2L, 2L);
        getServer().getScheduler().runTaskTimer(this, () -> {
            if (isActive()) perception = Perception.scan(vitia);
        }, 20L, 40L);
        getLogger().info("Vitia 0.3.0 — Vision");
    }

    @Override
    public void onDisable() {
        removeVitia();
    }

    private boolean isActive() {
        return vitia != null && vitia.isValid() && !vitia.isDead();
    }

    private void removeVitia() {
        if (isActive()) {
            vitia.remove();
        }
        vitia = null;
        wander = null;
        perception = null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length != 1) {
            return false;
        }
        String action = args[0].toLowerCase(Locale.ROOT);
        if (action.equals("look")) {
            if (!sender.hasPermission("vitia.manage")) {
                sender.sendMessage("You do not have permission to inspect Vitia.");
                return true;
            }
            sender.sendMessage(!isActive() ? "Vitia is not loaded." : perception == null
                    ? "Vitia is still observing." : perception.describe());
            return true;
        }
        if (action.equals("status")) {
            sender.sendMessage(isActive() ? "Vitia is present. State: " + wander.state() : "Vitia is not loaded.");
            return true;
        }
        if (!action.equals("spawn") && !action.equals("remove")
                && !action.equals("pause") && !action.equals("resume")) {
            return false;
        }
        if (!sender.hasPermission("vitia.manage")) {
            sender.sendMessage("You do not have permission to manage Vitia.");
            return true;
        }
        if (action.equals("pause") || action.equals("resume")) {
            if (!isActive()) {
                sender.sendMessage("Vitia is not loaded.");
                return true;
            }
            wander.setPaused(action.equals("pause"));
            sender.sendMessage("Vitia: " + (action.equals("pause") ? "I will stay here." : "I will explore."));
            return true;
        }
        if (action.equals("remove")) {
            if (!isActive()) {
                sender.sendMessage("Vitia is not loaded.");
                return true;
            }
            removeVitia();
            sender.sendMessage("Vitia has been removed.");
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Run this command in the game.");
            return true;
        }
        if (isActive()) {
            sender.sendMessage("Vitia is already present.");
            return true;
        }
        vitia = player.getWorld().spawn(player.getLocation(), Mannequin.class, entity -> {
            entity.customName(Component.text("Vitia"));
            entity.setCustomNameVisible(true);
            entity.setDescription(null);
            entity.setImmovable(true);
            entity.setInvulnerable(true);
            entity.setCollidable(false);
            entity.setPersistent(false);
        });
        wander = new WanderController(vitia.getLocation());
        perception = Perception.scan(vitia);
        sender.sendMessage("Vitia: Hello! I have arrived.");
        return true;
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !isActive()
                || !event.getRightClicked().getUniqueId().equals(vitia.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        event.getPlayer().sendMessage("Vitia: Hello, " + event.getPlayer().getName() + "!");
    }
}
