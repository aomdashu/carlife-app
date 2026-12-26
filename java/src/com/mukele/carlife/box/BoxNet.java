package com.mukele.carlife.box;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;

/**
 * 为「扫码上传壁纸」选择正确的局域网/热点 IPv4 地址。
 *
 * 原版 l5.smali 仅优先 wlan*，若先遍历到蜂窝(rmnet/ccmni/ppp)或 VPN(tun)
 * 就会把非局域网 IP 编进二维码，导致手机扫码后连不上车机。
 */
public final class BoxNet {

    private BoxNet() {
    }

    public static String pickLanIp() {
        String wifiLan = null;
        String anyLan = null;
        String fallback = null;
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) {
                return null;
            }
            while (ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (nif == null || !nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                String name = nif.getName();
                if (name == null) {
                    name = "";
                }
                String lower = name.toLowerCase();
                // 跳过蜂窝数据、VPN、虚拟接口
                if (lower.startsWith("rmnet") || lower.startsWith("ccmni")
                        || lower.startsWith("tun") || lower.startsWith("ppp")
                        || lower.startsWith("dummy") || lower.startsWith("sit")
                        || lower.startsWith("lo")) {
                    continue;
                }
                boolean isPreferred = lower.startsWith("wlan") || lower.startsWith("ap")
                        || lower.startsWith("swlan") || lower.startsWith("softap")
                        || lower.startsWith("p2p") || lower.startsWith("eth");

                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()
                            || addr.isLinkLocalAddress()) {
                        continue;
                    }
                    String ip = addr.getHostAddress();
                    if (ip == null || ip.length() == 0) {
                        continue;
                    }
                    boolean priv = isPrivateIpv4(ip);
                    if (isPreferred && priv) {
                        if (lower.startsWith("wlan") || lower.startsWith("ap")
                                || lower.startsWith("swlan") || lower.startsWith("softap")) {
                            return ip;
                        }
                        if (wifiLan == null) {
                            wifiLan = ip;
                        }
                    } else if (priv && anyLan == null) {
                        anyLan = ip;
                    } else if (fallback == null) {
                        fallback = ip;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (wifiLan != null) {
            return wifiLan;
        }
        if (anyLan != null) {
            return anyLan;
        }
        return fallback;
    }

    private static boolean isPrivateIpv4(String ip) {
        if (ip.startsWith("192.168.") || ip.startsWith("10.")) {
            return true;
        }
        if (ip.startsWith("172.")) {
            int dot = ip.indexOf('.', 4);
            if (dot > 4) {
                try {
                    int second = Integer.parseInt(ip.substring(4, dot));
                    return second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return false;
    }
}
