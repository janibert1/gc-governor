package nl.jdries.gcgovernor;

import com.sun.management.GarbageCollectionNotificationInfo;
import org.bukkit.plugin.java.JavaPlugin;

import javax.management.*;
import javax.management.openmbean.CompositeData;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.List;

public class GCGovernor extends JavaPlugin implements NotificationListener {

    private DatagramSocket socket;
    private InetAddress daemonAddress;
    private int daemonPort;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        String host = getConfig().getString("daemon-host", "127.0.0.1");
        daemonPort   = getConfig().getInt("daemon-port", 7878);

        try {
            socket        = new DatagramSocket();
            daemonAddress = InetAddress.getByName(host);

            List<GarbageCollectorMXBean> gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
            int hooked = 0;
            for (GarbageCollectorMXBean bean : gcBeans) {
                if (bean instanceof NotificationEmitter emitter) {
                    emitter.addNotificationListener(this, null, null);
                    hooked++;
                }
            }
            getLogger().info("GCGovernor active — hooked " + hooked + " GC bean(s), daemon at "
                    + host + ":" + daemonPort);
        } catch (Exception e) {
            getLogger().warning("GCGovernor failed to init: " + e.getMessage());
        }
    }

    @Override
    public void onDisable() {
        List<GarbageCollectorMXBean> gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
        for (GarbageCollectorMXBean bean : gcBeans) {
            if (bean instanceof NotificationEmitter emitter) {
                try { emitter.removeNotificationListener(this); } catch (Exception ignored) {}
            }
        }
        if (socket != null && !socket.isClosed()) socket.close();
    }

    @Override
    public void handleNotification(Notification notification, Object handback) {
        if (!GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION
                .equals(notification.getType())) return;

        try {
            GarbageCollectionNotificationInfo info = GarbageCollectionNotificationInfo
                    .from((CompositeData) notification.getUserData());

            // endTime == -1 means the notification fired at GC start (not yet complete)
            boolean gcStarting = info.getGcInfo().getEndTime() == -1;
            send(gcStarting ? (byte) 1 : (byte) 0);
        } catch (Exception ignored) {}
    }

    private void send(byte signal) {
        try {
            byte[] data = { signal };
            socket.send(new DatagramPacket(data, 1, daemonAddress, daemonPort));
        } catch (Exception ignored) {}
    }
}
