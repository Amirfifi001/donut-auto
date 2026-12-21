package com.donutauto;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

public class DonutAutoClient implements ClientModInitializer {
	public static final TaskManager TASKS = new TaskManager();
	public static final Safety SAFETY = new Safety();
	public static final Reconnect RECONNECT = new Reconnect();
	public static final PostJoin POSTJOIN = new PostJoin();
	public static final AutoEat AUTOEAT = new AutoEat();
	public static final ChatWatcher CHAT = new ChatWatcher();
	public static final LagWatch LAG = new LagWatch();
	public static final Schedule SCHEDULE = new Schedule();
	public static final GuiWatch GUIWATCH = new GuiWatch();
	public static final InvWatch INVWATCH = new InvWatch();

	public static void panic(MinecraftClient client) {
		boolean newlyHalted = !TASKS.isHalted();
		TASKS.halt(client);
		AUTOEAT.reset(client);
		GUIWATCH.arm(0);
		RECONNECT.cancelPending();
		POSTJOIN.reset();
		SAFETY.reset();
		LAG.reset();
		SCHEDULE.reset();
		if (newlyHalted) Alerts.notifyLocal("automatic controls halted; /donutauto resume to unlock");
	}

	@Override
	public void onInitializeClient() {
		Alerts.init();
		Config.reload();

		KeyBinding toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
			"key.donutauto.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J, "category.donutauto"));
		KeyBinding panicKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
			"key.donutauto.panic", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, "category.donutauto"));

		Commands.register();
		AnvilRecorder.init();
		CHAT.init();

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (panicKey.wasPressed()) panic(client);
			while (toggleKey.wasPressed()) {
				if (TASKS.isRunning()) {
					TASKS.stop(client, "stopped by key");
				} else if (!TASKS.start(client) && TASKS.isHalted()) {
					Alerts.notifyLocal("emergency stop active; use /donutauto resume");
				}
			}

			AnvilRecorder.tick(client);
			GUIWATCH.tick(client);
			boolean controlsEnabled = !TASKS.isHalted() && client.isWindowFocused();
			RECONNECT.tick(client, controlsEnabled);

			if (client.world == null || client.player == null) {
				SAFETY.reset();
				POSTJOIN.reset();
				AUTOEAT.reset(client);
				LAG.reset();
				SCHEDULE.onDisconnected();
				TASKS.tick(client, false);
				return;
			}
			if (!controlsEnabled || SAFETY.tick(client)) {
				AUTOEAT.reset(client);
				TASKS.tick(client, false);
				return;
			}

			boolean clearScreen = client.currentScreen == null;
			if (clearScreen) POSTJOIN.tick(client);
			LAG.tick(client);
			boolean screenOk = clearScreen || TASKS.currentOwnsScreens();
			boolean ready = screenOk && POSTJOIN.isReady() && !LAG.isLagging() && !SCHEDULE.isOnBreak();
			if (ready && clearScreen) AUTOEAT.tick(client);
			else AUTOEAT.reset(client);
			INVWATCH.tick(client);

			ready &= !AUTOEAT.isEating();
			SCHEDULE.tick(client, TASKS.isRunning() && ready);
			TASKS.tick(client, ready && !SCHEDULE.isOnBreak());
		});

		Alerts.info("DonutAuto loaded");
	}
}
