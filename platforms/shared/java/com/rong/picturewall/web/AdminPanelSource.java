package com.rong.picturewall.web;

public interface AdminPanelSource {
  AdminSnapshot snapshot();

  Result updateDisplay(String id, String source, int left, int top, int right, int bottom);

  Result removeDisplay(String id);

  default Result reload() {
    return Result.error("当前平台不支持在网页中重载配置");
  }

  default Result updateConfig(boolean enabled, String host, int port, String token) {
    return Result.error("当前平台不支持在线修改配置");
  }

  default AdminTerrain terrain(String world, int minX, int minZ, int maxX, int maxZ, int resolution) {
    return terrain(world, minX, minZ, maxX, maxZ, resolution, 0);
  }

  default AdminTerrain terrain(String world, int minX, int minZ, int maxX, int maxZ, int resolution, int step) {
    return null;
  }

  final class Result {
    public final boolean ok;
    public final String message;

    private Result(boolean ok, String message) {
      this.ok = ok;
      this.message = message;
    }

    public static Result ok(String message) {
      return new Result(true, message);
    }

    public static Result error(String message) {
      return new Result(false, message);
    }
  }
}
