package jwtc.android.chess.hotspotboard;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.net.InetAddress;
import org.junit.Test;

public class HotspotBoardServiceTest {
    @Test
    public void onlyTheSameAddressCanTakeOverAConnection() throws Exception {
        InetAddress opponent = InetAddress.getByName("192.168.1.20");

        assertTrue(
                HotspotBoardService.isSameDevice(opponent, InetAddress.getByName("192.168.1.20")));
        assertFalse(
                HotspotBoardService.isSameDevice(opponent, InetAddress.getByName("192.168.1.21")));
        assertFalse(HotspotBoardService.isSameDevice(null, opponent));
        assertFalse(HotspotBoardService.isSameDevice(null, null));
    }
}
