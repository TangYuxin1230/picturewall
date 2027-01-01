package com.rong.picturewall.web;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Local IPv4 addresses other devices can use to reach the admin panel. */
public final class AdminNetwork {
  private AdminNetwork() {
  }

  public static List<String> localAddresses() {
    List<String> addresses = new ArrayList<>();
    try {
      for (NetworkInterface networkInterface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
        if (!networkInterface.isUp() || networkInterface.isLoopback() || networkInterface.isVirtual()) {
          continue;
        }
        for (InetAddress address : Collections.list(networkInterface.getInetAddresses())) {
          if (!(address instanceof Inet4Address) || address.isLoopbackAddress() || address.isLinkLocalAddress()) {
            continue;
          }
          String host = address.getHostAddress();
          if (host != null && !host.isBlank() && !addresses.contains(host)) {
            addresses.add(host);
          }
        }
      }
    } catch (Exception ignored) {
      // no network interfaces available
    }
    addresses.sort(String::compareTo);
    return addresses;
  }
}
