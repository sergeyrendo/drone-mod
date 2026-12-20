package dev.kvn;

/** Exercise receiver selection without bootstrapping Minecraft. */
public final class ChuykaScanTest {
    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        int[][] bounds = {{900,1800}, {2870,4080}, {4860,6060}};
        for (int band=0; band<3; band++) {
            int first = band * ChuykaScan.PER_BAND;
            require(ChuykaScan.frequency(first) == bounds[band][0], "Lower boundary");
            require(ChuykaScan.frequency(first + ChuykaScan.PER_BAND - 1) == bounds[band][1], "Upper boundary");
            for (int i=0; i<ChuykaScan.PER_BAND; i++) {
                int channel = ChuykaScan.channel(first + i - ChuykaScan.CHANNELS);
                require(ChuykaScan.band(channel) == band, "All channels reachable with signed identity hashes");
            }
            for (int t=0; t<40; t++) require(ChuykaScan.sweep(40L*band + t) == band, "Two seconds per band");
        }
        require(ChuykaScan.sweep(120) == 0, "Six-second sweep");

        var scan = new ChuykaScan();
        int low = 0, mid = ChuykaScan.PER_BAND, high = ChuykaScan.CHANNELS-1;
        scan.begin();
        scan.add(low, 1, 257*257);
        require(scan.finish() == 0 && scan.target() == -1, "Reject outside radius");
        scan.begin();
        scan.add(low, 1, 256*256);
        require(scan.finish() == 1 && scan.target() == 1, "Edge of sensitivity");
        scan.begin();
        scan.add(low, 1, 200*200);
        scan.add(mid, 2, 128*128);
        scan.add(mid, 3, 64*64);
        require(scan.finish() == 2 && scan.target() == 3 && scan.levels()[mid] == 75, "Strongest on shared frequency");
        scan.begin();
        scan.add(mid, 3, 64*64);
        scan.add(high, 4, 63*63);
        require(scan.finish() == 3 && scan.target() == 3, "Stable lock with a new weak competitor");
        require(scan.finish() == 0, "No repeated alarm");
        scan.add(high, 4, 16*16);
        require(scan.finish() == 0 && scan.target() == 4, "Automatic handover");
        scan.toggle(0);
        scan.finish();
        require(scan.manual() && scan.tuned() == high, "VRX retains the current frequency");
        scan.step(1);
        scan.finish();
        require(scan.tuned() == low && scan.target() == -1, "Wrap and stay on empty channel");
        scan.step(-1);
        require(scan.finish() == 3 && scan.target() == 4, "Reverse wrap and reacquire");
        scan.begin();
        scan.add(mid, 3, 1);
        require(scan.finish() == 0 && scan.target() == -1 && scan.tuned() == high, "Signal loss in manual mode");
        scan.toggle(2);
        require(scan.finish() == 2 && scan.target() == 3, "Return to automatic mode");
        scan.begin();
        require(scan.finish() == 0 && scan.tuned() == -1 && scan.target() == -1, "Signal loss in automatic mode");
        System.out.println("Chuyka scan tests passed");
    }
}
