package com.rong.picturewall.web;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Announces the admin panel on the local network so desktop clients can discover servers. */
public final class AdminBeacon {
  public static final int PORT = 47823;
  private static final long INTERVAL_MS = 3000L;
  private static volatile Thread thread;
  private static volatile DatagramSocket socket;

  private AdminBeacon() {
  }

  public static String payload(
      String version,
      String platform,
      String minecraftVersion,
      String world,
      int port,
      boolean singleplayer
  ) {
    String host = preferredHost();
    if (host.isEmpty() || port <= 0) {
      return null;
    }
    return "{\"app\":\"PictureWall\",\"beacon\":1"
        + ",\"version\":" + AdminWebServer.quote(version)
        + ",\"platform\":" + AdminWebServer.quote(platform)
        + ",\"minecraftVersion\":" + AdminWebServer.quote(minecraftVersion)
        + ",\"world\":" + AdminWebServer.quote(world == null ? "" : world)
        + ",\"host\":" + AdminWebServer.quote(host)
        + ",\"port\":" + port
        + ",\"singleplayer\":" + singleplayer
        + "}";
  }

  public static synchronized void start(Logger logger, String payloadJson) {
    stop();
    if (payloadJson == null || payloadJson.isBlank()) {
      return;
    }
    byte[] payload = payloadJson.getBytes(StandardCharsets.UTF_8);
    Thread worker = new Thread(() -> {
      try (DatagramSocket created = new DatagramSocket()) {
        created.setBroadcast(true);
        socket = created;
        while (!Thread.currentThread().isInterrupted()) {
          List<InetAddress> targets = broadcastTargets();
          for (InetAddress target : targets) {
            try {
              created.send(new DatagramPacket(payload, payload.length, target, PORT));
            } catch (Exception ignored) {
              // a single interface may reject broadcasts
            }
          }
          Thread.sleep(INTERVAL_MS);
        }
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      } catch (Exception exception) {
        if (logger != null) {
          logger.log(Level.FINE, "Picture Wall LAN beacon stopped", exception);
        }
      } finally {
        socket = null;
      }
    }, "picturewall-beacon");
    worker.setDaemon(true);
    thread = worker;
    worker.start();
  }

  public static synchronized void stop() {
    Thread worker = thread;
    thread = null;
    if (worker != null) {
      worker.interrupt();
    }
    DatagramSocket current = socket;
    socket = null;
    if (current != null) {
      try {
        current.close();
      } catch (Exception ignored) {
        // already closed
      }
    }
  }

  private static String preferredHost() {
    List<String> addresses = AdminNetwork.localAddresses();
    for (String address : addresses) {
      if (address.startsWith("192.168.")) {
        return address;
      }
    }
    for (String address : addresses) {
      if (address.startsWith("10.")) {
        return address;
      }
    }
    for (String address : addresses) {
      if (address.startsWith("172.")) {
        return address;
      }
    }
    return addresses.isEmpty() ? "" : addresses.get(0);
  }

  private static List<InetAddress> broadcastTargets() {
    List<InetAddress> targets = new ArrayList<>();
    try {
      for (NetworkInterface networkInterface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
        if (!networkInterface.isUp() || networkInterface.isLoopback()) {
          continue;
        }
        for (InterfaceAddress address : networkInterface.getInterfaceAddresses()) {
          InetAddress broadcast = address.getBroadcast();
          if (broadcast != null && !targets.contains(broadcast)) {
            targets.add(broadcast);
          }
        }
      }
    } catch (Exception ignored) {
      // no usable interfaces
    }
    try {
      InetAddress everyone = InetAddress.getByName("255.255.255.255");
      if (!targets.contains(everyone)) {
        targets.add(everyone);
      }
    } catch (Exception ignored) {
      // broadcast address unavailable
    }
    return targets;
  }
}
