package com.rong.picturewall.web;

import java.util.List;

public final class AdminSnapshot {
  public final String serverName;
  public final String platform;
  public final String version;
  public final String minecraftVersion;
  public final String configPath;
  public final String panelHost;
  public final int panelPort;
  public final int onlinePlayers;
  public final int maxPlayers;
  public final int frameCount;
  public final int linkedGroups;
  public final long uptimeSeconds;
  public final boolean canRemoveDisplays;
  public final List<String> players;
  public final List<AdminDisplay> displays;
  public final AdminConfigView config;

  public AdminSnapshot(
      String serverName,
      String platform,
      String version,
      String minecraftVersion,
      String configPath,
      String panelHost,
      int panelPort,
      int onlinePlayers,
      int maxPlayers,
      int frameCount,
      int linkedGroups,
      long uptimeSeconds,
      boolean canRemoveDisplays,
      List<String> players,
      List<AdminDisplay> displays,
      AdminConfigView config
  ) {
    this.serverName = serverName;
    this.platform = platform;
    this.version = version;
    this.minecraftVersion = minecraftVersion;
    this.configPath = configPath;
    this.panelHost = panelHost;
    this.panelPort = panelPort;
    this.onlinePlayers = onlinePlayers;
    this.maxPlayers = maxPlayers;
    this.frameCount = frameCount;
    this.linkedGroups = linkedGroups;
    this.uptimeSeconds = uptimeSeconds;
    this.canRemoveDisplays = canRemoveDisplays;
    this.players = players;
    this.displays = displays;
    this.config = config;
  }
}
