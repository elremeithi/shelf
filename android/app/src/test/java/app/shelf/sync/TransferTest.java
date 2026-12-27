package app.shelf.sync;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The checksums; the sending itself is tried by TransferRun, over a bad network. */
public class TransferTest {
    /** These are what libtorrent 2.1 says of the same bytes. */
    @Test
    public void asBitTorrent() {
        same(1, "6e340b9cffb37a989ca544e6bb780a2c78901d3fb33738768511a30617afa01d");
        same(16384, "15345b8bcf83c9acd70121ebacc0aae2b90b2995b90a5143382a4f29fd125083");
        same(16385, "4f06ab5d81301a6be8740291d8491edb35843daecf491a50c4d22d92eaf9acbc");
        same(100000, "26ce98d1c2ad96891be47b6d01b8a5a8d5a91866997522ee3a57ae0ba846bba9");
        same(524288, "7b73e54d10e54dad81ff329e4de18034f8b5f89504713207269670462f00eb7c");
        same(524289, "f263d7f6a7aff3a8120baed69daf0a3ae6d768b0f27c3408a35fcafcda186d07");
        same(1572864, "1fbf8f5ff90c0eef83691b34033de31be65a16c84e6c5547c3158a13c0430257");
        same(5000000, "f49a35d1cf456051bfa0c4e15fe7cb17a0676b1f613acfd1fc63db2c43a37ba6");
    }

    private static void same(int n, String root) {
        List<byte[]> l = new ArrayList<>();
        byte[] x = new byte[n];
        for (int i = 0; i < n; i++) x[i] = (byte) (i * 7 + i / 251);
        for (int i = 0; i < n; i += Transfer.MIN) {
            byte[] p = Arrays.copyOfRange(x, i, Math.min(n, i + Transfer.MIN));
            l.add(Transfer.pieceSum(p, p.length, Transfer.MIN, n <= Transfer.MIN));
        }
        assertEquals(n + " bytes", root, ShelfClient.hex(Transfer.root(l, Transfer.MIN)));
    }

    @Test
    public void pieceSizes() {
        assertEquals(128 << 10, Transfer.pieceSize(0));
        assertEquals(128 << 10, Transfer.pieceSize(1L << 34));
        assertEquals(256 << 10, Transfer.pieceSize((1L << 34) + 1));
        assertEquals(8 << 20, Transfer.pieceSize(1L << 40));
    }
}
