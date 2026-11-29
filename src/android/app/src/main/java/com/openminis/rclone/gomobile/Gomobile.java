package com.openminis.rclone.gomobile;
/**
 * Omega Bot build stub for the gomobile binding (rclone backup remotes + tailscale/net helpers).
 * The real rclone.aar is produced from Go sources by deps/build_rclone_android.sh and was not
 * available in this build environment. Every call reports a structured "not bundled" error so the
 * callers' existing error paths handle it (backup to local folder still works).
 */
public final class Gomobile {
  private Gomobile() {}
  public static final String ERR = "{\"ok\":false,\"error\":\"gomobile (rclone/tailscale) not bundled in Omega Bot build\"}";
  public static String netConfigure(Object... a) { return ERR; }
  public static String netDecide(Object... a) { return ERR; }
  public static String netDiagnose(Object... a) { return ERR; }
  public static String netHealth(Object... a) { return ERR; }
  public static String netHookRoutes(Object... a) { return ERR; }
  public static String netProbe(Object... a) { return ERR; }
  public static String netSelfTest(Object... a) { return ERR; }
  public static String netShellProbe(Object... a) { return ERR; }
  public static String netStatus(Object... a) { return ERR; }
  public static String netStop(Object... a) { return ERR; }
  public static String netTestUpstream(Object... a) { return ERR; }
  public static String netXparentStart(Object... a) { return ERR; }
  public static String netXparentStatus(Object... a) { return ERR; }
  public static String netXparentStop(Object... a) { return ERR; }
  public static String rcloneInitialize(Object... a) { return ERR; }
  public static RcloneRPCResult rcloneRPC(String method, String input) { RcloneRPCResult r = new RcloneRPCResult(); r.output = ERR; r.status = 503L; return r; }
  public static String netHookRoutes2(Object... a) { return ERR; }
  public static String rcloneSetSocks(Object... a) { return ERR; }
  public static String tsDialTest(Object... a) { return ERR; }
  public static String tsLogout(Object... a) { return ERR; }
  public static String tsNetworkChanged(Object... a) { return ERR; }
  public static String tsRoutes(Object... a) { return ERR; }
  public static String tsSetAcceptRoutes(Object... a) { return ERR; }
  public static String tsSetDefaultRouteInterface(Object... a) { return ERR; }
  public static String tsSetExitNode(Object... a) { return ERR; }
  public static String tsSetInterfaces(Object... a) { return ERR; }
  public static String tsStart(Object... a) { return ERR; }
  public static String tsStatus(Object... a) { return ERR; }
  public static String tsStop(Object... a) { return ERR; }
  public static void tsSetLogger(LogSink s) {}
}
