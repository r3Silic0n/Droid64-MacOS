package droid64.d64;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;

import javax.swing.JTextArea;

import org.junit.Assert;
import org.junit.Test;

import droid64.gui.ConsoleStream;

/** Turbo Tape 64 files of a TAP image. */
public class TapTurboTape64Test {

	private static void put(ByteArrayOutputStream out, int value) {
		for (int bit = 7; bit >= 0; bit--) {
			out.write((value >> bit & 1) != 0 ? 0x30 : 0x1b);
		}
	}

	private static void leader(ByteArrayOutputStream out) {
		for (int i = 0; i < 100; i++) {
			put(out, 2);
		}
		for (int i = 9; i > 0; i--) {
			put(out, i);
		}
	}

	private static byte[] tape(byte[] prg, String name, int checksumError) {
		var out = new ByteArrayOutputStream();
		int start = 0x0801;
		int end = start + prg.length;
		leader(out);
		for (int v : new int[] { 1, start & 255, start >> 8, end & 255, end >> 8, 0 }) {
			put(out, v);
		}
		for (int i = 0; i < 16; i++) {
			put(out, i < name.length() ? name.charAt(i) : ' ');
		}
		for (int i = 0; i < 171; i++) {
			put(out, ' ');
		}
		leader(out);
		put(out, 0);
		int x = checksumError;
		for (byte b : prg) {
			put(out, b & 255);
			x ^= b & 255;
		}
		put(out, x);
		for (int i = 0; i < 50; i++) {
			put(out, 0);
		}
		var tap = new byte[20 + out.size()];
		System.arraycopy("C64-TAPE-RAW".getBytes(), 0, tap, 0, 12);
		tap[12] = 1;
		for (int i = 0; i < 4; i++) {
			tap[16 + i] = (byte) (out.size() >> 8 * i);
		}
		System.arraycopy(out.toByteArray(), 0, tap, 20, out.size());
		return tap;
	}

	private static DiskImage load(byte[] tap) throws Exception {
		var file = File.createTempFile("tt64", ".tap");
		file.deleteOnExit();
		Files.write(file.toPath(), tap);
		var image = DiskImage.getDiskImage(file, new ConsoleStream(new JTextArea()));
		image.readBAM();
		image.readDirectory();
		return image;
	}

	@Test
	public void testFile() throws Exception {
		var prg = new byte[3000];
		new java.util.Random(64).nextBytes(prg);
		for (int error : new int[] { 0, 0x55 }) {	// a wrong checksum still gives the data
			var image = load(tape(prg, "HELLO", error));
			Assert.assertEquals(1, image.getFilesUsedCount());
			Assert.assertEquals("HELLO", image.getCbmFile(0).getName());
			var data = image.getFileData(0);
			Assert.assertEquals(prg.length + 2, data.length);
			Assert.assertEquals(0x01, data[0]);
			Assert.assertEquals(0x08, data[1]);
			Assert.assertArrayEquals(prg, java.util.Arrays.copyOfRange(data, 2, data.length));
			Assert.assertFalse(((Tap) image).isLoaderOnly(0));
		}
	}
}
