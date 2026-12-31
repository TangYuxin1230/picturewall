package com.rong.picturewall.web;

public final class AdminConfigView {
  public final boolean enabled;
  public final String host;
  public final int port;
  public final String token;
  public final String configPath;

  public AdminConfigView(boolean enabled, String host, int port, String token, String configPath) {
    this.enabled = enabled;
    this.host = host == null ? "" : host;
    this.port = port;
    this.token = token == null ? "" : token;
    this.configPath = configPath == null ? "" : configPath;
  }
}
