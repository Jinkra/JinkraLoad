package cn.slatt.load;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.util.Locale;

/**
 * PlaceholderAPI 扩展，给 TAB 底部用（TAB 经 TAB-Bridge 取值）。放在大厅 plugins/PlaceholderAPI/expansions，/papi register 即可生效，不用重启。
 *   %jinkra_load%      内存、CPU、带宽占用和 TPS 轮流显示（仪表条加数字，每 4 秒换一项，仪表条平滑滑到下一项）
 *   %jinkra_load_lite% 同上，直接切换，人多时省流量
 *   %jinkra_stats%     同样几项的纯数字，给网页控制面板的公开状态接口用
 * 内存是整台服务器真正用掉的量：大厅开服时用 -Xms16G 预先占住、但还空着的部分不算，否则会一直显示快满了；
 * Java 攒着没清理的临时内存（Eden 区）也不算，它会涨到好几 G 再一次清空，算进去数字会来回跳。
 * 带宽是整台服务器的上传速度，按 100 Mbps 算比例。TPS 是大厅最近 5 秒的平均值，满格是 20。
 */
public final class LoadExpansion extends PlaceholderExpansion {
    private static final int PAGE_MS = 4000, SLIDE_MS = 800, BARS = 10;
    private static final double LINK_BPS = 100e6;
    private static final String[] LABEL = {"内存", "CPU", "带宽", "TPS"}; // 都是 18 像素宽，换项时整行不会晃
    private static final int[] COLOR = {0x4CC9F0, 0xFFB347, 0xC77DFF, 0x6BE585}, FULL = {100, 100, 100, 200}; // TPS 存的是十倍，200 就是 20.0
    private static final int GRAY = 0xAAAAAA, EMPTY = 0x55555F, RED = 0xFF5555;

    private final com.sun.management.OperatingSystemMXBean os =
            (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
    private final Nic nic = Nic.open();
    private double ram, cpu, net;
    private long at, sent = -1;
    private int[] shown; // 正在显示的数字停留时不变，只更新没露面的几项：TAB 每变一次就要给所有人重发整个顶部和底部

    @Override public String getIdentifier() { return "jinkra"; }
    @Override public String getAuthor() { return "Jinkra"; }
    @Override public String getVersion() { return "1.4.1"; }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        if (params.equals("stats")) return stats();
        boolean lite = params.equals("load_lite");
        if (!lite && !params.equals("load")) return null;
        long now = System.currentTimeMillis();
        synchronized (this) {
            if (now - at >= 1000) sample(now);
            int[] pct = {round(ram), round(cpu), round(net), (int) Math.round(Math.min(20, Bukkit.getTPS()[0]) * 10)};
            long in = now % PAGE_MS;
            if (shown == null) shown = pct;
            else if (in >= SLIDE_MS && in < PAGE_MS - SLIDE_MS) for (int i = 0; i < pct.length; i++) if (i != now / PAGE_MS % pct.length) shown[i] = pct[i];
            return load(now, shown, !lite);
        }
    }

    private synchronized String stats() {
        long now = System.currentTimeMillis();
        if (now - at >= 1000) sample(now);
        double total = os.getTotalMemorySize() / (double) (1L << 30);
        return String.format(Locale.ROOT, "memory=%.1f/%.1f cpu=%.1f upload=%.2f tps=%.1f mspt=%.1f",
                Math.max(0, ram) * total, total, cpu * 100, net * LINK_BPS / 1e6, Math.min(20, Bukkit.getTPS()[0]), Bukkit.getAverageTickTime());
    }

    /** 每秒取样一次并做平滑，避免数字乱跳。很久没取过（没人在线时 TAB 不取）就直接用新值 */
    private void sample(long now) {
        boolean first = now - at > 10_000;
        long idle = Runtime.getRuntime().freeMemory();
        for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) if (p.getName().contains("Eden")) idle += p.getUsage().getUsed();
        double total = os.getTotalMemorySize(), m = (total - os.getFreeMemorySize() - idle) / total, c = os.getCpuLoad();
        ram = first ? m : ram * 0.8 + m * 0.2;
        if (c >= 0) cpu = first ? c : cpu * 0.6 + c * 0.4;
        long s = nic == null ? -1 : nic.sentBytes();
        if (s >= sent && sent >= 0) {
            double n = (s - sent) * 8000.0 / (now - at) / LINK_BPS;
            net = first ? n : net * 0.6 + n * 0.4;
        }
        sent = s;
        at = now;
    }
    private static int round(double v) { return (int) Math.round(Math.max(0, Math.min(1, v)) * 100); }

    /** 一格内容：标签、十格仪表条、数字。每个颜色都要收尾，否则会染到后面的“时间” */
    static String load(long ms, int[] pct, boolean smooth) {
        int n = LABEL.length, page = (int) (ms / PAGE_MS % n), other = page;
        double t = 0; // 往 other 那一项靠多少：换项的那一刻正好各一半
        long in = ms % PAGE_MS;
        if (smooth && in >= PAGE_MS - SLIDE_MS / 2) { other = (page + 1) % n; t = ease((in - PAGE_MS + SLIDE_MS / 2.0) / SLIDE_MS); }
        else if (smooth && in < SLIDE_MS / 2) { other = (page + n - 1) % n; t = ease(0.5 - (double) in / SLIDE_MS); }
        int color = mix(COLOR[page], COLOR[other], t);
        double level = bar(page, pct) + (bar(other, pct) - bar(page, pct)) * t;
        StringBuilder b = new StringBuilder(paint(GRAY, LABEL[page])).append(" <b><gradient"); // 渐变的颜色数等于格数，就是逐格指定颜色，比每格写一对标签省流量
        for (int k = 0; k < BARS; k++) b.append(String.format(Locale.ROOT, ":#%06X", mix(EMPTY, color, Math.max(0, Math.min(1, level - k)))));
        boolean tps = page == 3, bad = tps ? pct[page] < 150 : pct[page] >= (page == 0 ? 95 : 85);
        b.append('>').append("|".repeat(BARS)).append("</gradient></b> ").append(paint(bad ? RED : color, tps ? String.format(Locale.ROOT, "%.1f", pct[page] / 10.0) : pct[page] + "%"));
        // 数字宽度：20.0 是 20 像素，9.5 是 14，百分比三位 24、两位 18、一位 12。都补到 28，换项时后面的“时间”不会动
        if (tps) return b.append(pct[page] < 100 ? "<b>  </b> " : "  ").toString();
        return b.append(pct[page] < 10 ? "    " : pct[page] < 100 ? "<b>  </b>" : " ").toString();
    }
    /** 仪表条亮几格，最后一格按零头半亮；只要不是 0 就至少看得见半格 */
    private static double bar(int i, int[] pct) { return pct[i] == 0 ? 0 : Math.max(0.5, (double) pct[i] * BARS / FULL[i]); }
    private static double ease(double t) { return t * t * (3 - 2 * t); }
    private static int mix(int a, int b, double t) {
        int o = 0;
        for (int k = 16; k >= 0; k -= 8) o |= (int) Math.round((a >> k & 255) + ((b >> k & 255) - (a >> k & 255)) * t) << k;
        return o;
    }
    private static String paint(int c, String text) { return String.format(Locale.ROOT, "<#%06X>%s</#%06X>", c, text, c); }

    /** 直接向 Windows 要物理网卡的累计上传字节数（netstat -e 会把同一份流量重复算几遍，不能用） */
    private record Nic(MethodHandle getTable, MethodHandle freeTable) {
        private static final long ROW = 1352, FLAGS = 1152, OPER_STATUS = 1156, OUT_OCTETS = 1280; // MIB_IF_ROW2（64 位）

        /** 不是 Windows 或系统不支持时返回 null，带宽就显示 0% */
        static Nic open() {
            try {
                Linker linker = Linker.nativeLinker();
                SymbolLookup dll = SymbolLookup.libraryLookup("iphlpapi", Arena.global());
                return new Nic(linker.downcallHandle(dll.find("GetIfTable2").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)),
                        linker.downcallHandle(dll.find("FreeMibTable").orElseThrow(), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS)));
            } catch (Throwable e) {
                return null;
            }
        }

        long sentBytes() {
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment out = arena.allocate(ValueLayout.ADDRESS);
                if ((int) getTable.invokeExact(out) != 0) return -1;
                MemorySegment table = out.get(ValueLayout.ADDRESS, 0);
                try {
                    int n = table.reinterpret(8).get(ValueLayout.JAVA_INT, 0);
                    MemorySegment rows = table.reinterpret(8 + n * ROW);
                    long sum = 0;
                    for (int i = 0; i < n; i++) {
                        long r = 8 + i * ROW;
                        int flags = rows.get(ValueLayout.JAVA_BYTE, r + FLAGS); // 第 1 位：物理网卡；第 2 位：过滤层，是重复的
                        if ((flags & 3) == 1 && rows.get(ValueLayout.JAVA_INT, r + OPER_STATUS) == 1) sum += rows.get(ValueLayout.JAVA_LONG, r + OUT_OCTETS);
                    }
                    return sum;
                } finally {
                    freeTable.invokeExact(table);
                }
            } catch (Throwable e) {
                return -1;
            }
        }
    }
}
