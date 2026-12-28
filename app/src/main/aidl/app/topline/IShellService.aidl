package app.topline;
import app.topline.IBarTouch;
import app.topline.IChanged;
import android.os.Bundle;
interface IShellService {
    void destroy() = 16777114;
    String exec(in String[] cmd) = 1;
    /** Returns null on success, else the error. */
    String setStockHidden(boolean hidden) = 2;
    /** Reports gestures that start within [bar] px of the top of a [w] x [h] screen. Null stops. Returns null on success. */
    String watchBar(IBarTouch cb, int w, int h, int rotation, int bar) = 3;
    /** Scans while [cb] is set and calls it when results arrive. Null stops. */
    String watchWifi(IChanged cb) = 4;
    List<Bundle> wifiList() = 5;
    /** Joins a saved network by [id], or a new one when [id] is -1. */
    String wifiJoin(int id, String ssid, String type, String password) = 6;
    String wifiForget(int id) = 7;
    List<Bundle> btList() = 8;
    String btConnect(String address, boolean on) = 9;
}
