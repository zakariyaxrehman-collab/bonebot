package com.example.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * BoneBot for BananaSMP.
 * /shop -> Mob Drops -> Bones -> buy until inventory is full (36 stacks)
 * /order -> deliver bones to the order that pays the most per item. Loop.
 * Toggle in game with: /bonebot
 */
public class ExampleModClient implements ClientModInitializer {

	// ====== CHANGE THESE to match the real menu text (lowercase) ======
	static final String CATEGORY_TEXT = "mob drops";
	static final String BUY_TEXT = "buy";
	// ==================================================================

	enum State { OFF, OPEN_SHOP, CATEGORY, BONES, BUY, OPEN_ORDER, DELIVER }

	State state = State.OFF;
	int cooldown = 0;
	int stuck = 0;
	static final Pattern PRICE = Pattern.compile("\\$([\\d,.]+)([kKmMbB]?)");

	@Override
	public void onInitializeClient() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
			dispatcher.register(ClientCommandManager.literal("bonebot").executes(ctx -> {
				state = (state == State.OFF) ? State.OPEN_SHOP : State.OFF;
				stuck = 0;
				cooldown = 0;
				ctx.getSource().sendFeedback(Component.literal("BoneBot " + (state == State.OFF ? "OFF" : "ON")));
				return 1;
			})));

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (state == State.OFF || mc.player == null) return;
			if (cooldown-- > 0) return;
			if (++stuck > 300) { // safety stop after ~15s of nothing happening
				state = State.OFF;
				mc.player.displayClientMessage(Component.literal("BoneBot stopped (stuck)"), false);
				return;
			}
			tick(mc);
		});
	}

	void go(State next, int wait) {
		state = next;
		cooldown = wait;
		stuck = 0;
	}

	void tick(Minecraft mc) {
		switch (state) {
			case OPEN_SHOP -> {
				mc.player.connection.sendCommand("shop");
				go(State.CATEGORY, 15);
			}
			case CATEGORY -> {
				AbstractContainerMenu m = menu(mc);
				if (m == null) return;
				Slot s = findByName(m, CATEGORY_TEXT);
				if (s != null) {
					click(mc, m, s);
					go(State.BONES, 8);
				}
			}
			case BONES -> {
				AbstractContainerMenu m = menu(mc);
				if (m == null) return;
				Slot s = findBone(mc, m, false);
				if (s != null) {
					click(mc, m, s);
					go(State.BUY, 8);
				}
			}
			case BUY -> {
				AbstractContainerMenu m = menu(mc);
				if (m == null) return;
				if (mc.player.getInventory().getFreeSlot() == -1) { // full = 36 stacks
					mc.player.closeContainer();
					go(State.OPEN_ORDER, 10);
					return;
				}
				Slot s = findByName(m, BUY_TEXT);
				if (s == null) s = findBone(mc, m, false);
				if (s != null) click(mc, m, s);
				cooldown = 3;
			}
			case OPEN_ORDER -> {
				mc.player.connection.sendCommand("order");
				go(State.DELIVER, 15);
			}
			case DELIVER -> {
				AbstractContainerMenu m = menu(mc);
				if (m == null) return;
				ItemStack carried = m.getCarried();
				if (carried.isEmpty()) {
					Slot mine = findBone(mc, m, true); // bones in my inventory
					if (mine == null) { // none left -> restart loop
						mc.player.closeContainer();
						go(State.OPEN_SHOP, 20);
						return;
					}
					click(mc, m, mine); // pick up onto cursor
				} else {
					Slot best = null;
					double bestPrice = -1;
					for (Slot s : m.slots) {
						if (s.container == mc.player.getInventory()) continue;
						ItemStack st = s.getItem();
						if (!st.is(Items.BONE)) continue;
						double p = price(st, mc);
						if (p > bestPrice) {
							bestPrice = p;
							best = s;
						}
					}
					if (best != null) click(mc, m, best); // click the top-paying order
				}
				cooldown = 4;
			}
			default -> {}
		}
	}

	AbstractContainerMenu menu(Minecraft mc) {
		if (mc.screen instanceof AbstractContainerScreen<?> s) return s.getMenu();
		return null;
	}

	void click(Minecraft mc, AbstractContainerMenu m, Slot s) {
		mc.gameMode.handleInventoryMouseClick(m.containerId, s.index, 0, ClickType.PICKUP, mc.player);
	}

	Slot findByName(AbstractContainerMenu m, String text) {
		for (Slot s : m.slots) {
			ItemStack st = s.getItem();
			if (!st.isEmpty() && st.getHoverName().getString().toLowerCase().contains(text)) return s;
		}
		return null;
	}

	// mine=true: bones in your own inventory; mine=false: bones in the open menu
	Slot findBone(Minecraft mc, AbstractContainerMenu m, boolean mine) {
		for (Slot s : m.slots) {
			boolean inMine = s.container == mc.player.getInventory();
			if (inMine == mine && s.getItem().is(Items.BONE)) return s;
		}
		return null;
	}

	double price(ItemStack st, Minecraft mc) {
		for (Component line : st.getTooltipLines(Item.TooltipContext.EMPTY, mc.player, TooltipFlag.NORMAL)) {
			Matcher m = PRICE.matcher(line.getString());
			if (m.find()) {
				double v = Double.parseDouble(m.group(1).replace(",", ""));
				return switch (m.group(2).toLowerCase()) {
					case "k" -> v * 1e3;
					case "m" -> v * 1e6;
					case "b" -> v * 1e9;
					default -> v;
				};
			}
		}
		return -1;
	}
}
