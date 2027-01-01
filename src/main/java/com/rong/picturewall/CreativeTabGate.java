package com.rong.picturewall;

import java.util.function.BooleanSupplier;

/**
 * Guards the creative tab entries: items are only offered when the current server understands them.
 * The client installs the real check; on a dedicated server the default keeps everything visible.
 */
public final class CreativeTabGate {
	private static volatile BooleanSupplier serverSupportsMod = () -> true;

	private CreativeTabGate() {
	}

	public static void setCheck(BooleanSupplier check) {
		serverSupportsMod = check == null ? () -> true : check;
	}

	public static boolean isServerCompatible() {
		try {
			return serverSupportsMod.getAsBoolean();
		} catch (Throwable throwable) {
			return true;
		}
	}
}
