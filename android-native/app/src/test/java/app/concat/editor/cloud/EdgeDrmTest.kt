package app.concat.editor.cloud

import org.junit.Assert.assertEquals
import org.junit.Test

class EdgeDrmTest {
    @Test fun knownTokens() {
        assertEquals(
            "2CD23A2CA0B2595A-F3C846C370E05F9CC83ACC5F995C5F5D87A4D0F14CE8936A0F902E64099E38A2",
            EdgeDrm.secMsGec(1700000000000L),
        )
        assertEquals(
            "B538F7BBB3CD8361-E46801D7149FAB338E06D8EE425515989069F4E177D2D6E7B0E7B586BD9F1D86",
            EdgeDrm.secMsGec(1765000000000L),
        )
    }
}
