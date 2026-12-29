package droid64.d64;

import java.io.File;
import java.util.Arrays;
import java.util.List;

import droid64.gui.BAMPanel.BamTrack;
import droid64.gui.ConsoleStream;

/**<pre style='font-family:sans-serif;'>
 * Created on 2015-Oct-15
 *
 *   droiD64 - A graphical file manager for D64 files
 *   Copyright (C) 2015 Henrik Wetterström
 *
 *   This program is free software; you can redistribute it and/or modify
 *   it under the terms of the GNU General Public License as published by
 *   the Free Software Foundation; either version 2 of the License, or
 *   (at your option) any later version.
 *
 *   This program is distributed in the hope that it will be useful,
 *   but WITHOUT ANY WARRANTY; without even the implied warranty of
 *   MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *   GNU General Public License for more details.
 *
 *   You should have received a copy of the GNU General Public License
 *   along with this program; if not, write to the Free Software
 *   Foundation, Inc., 59 Temple Place, Suite 330, Boston, MA  02111-1307  USA
 *
 *   http://droid64.sourceforge.net
 *
 * @author Henrik
 * </pre>
 */
public class T64 extends DiskImage {

	private static final long serialVersionUID = 1L;
	private static final String T64_SIGNATURE = "C64S tape file\r\n";
	private static final byte SPACE = 0x20;

	public T64(DiskImageType imageFormat, ConsoleStream consoleStream) {
		this.imageFormat  = imageFormat;
		this.feedbackStream = consoleStream;
		initCbmFile(0);
		bam = new CbmBam(1, 1);
	}

	public T64(DiskImageType imageFormat, byte[] imageData, ConsoleStream consoleStream) {
		this.imageFormat  = imageFormat;
		this.feedbackStream = consoleStream;
		cbmDisk = imageData;
		int entryCapacity = Utility.getInt16(cbmDisk, 0x22);
		filesUsedCount = Utility.getInt16(cbmDisk, 0x24);
		initCbmFile(entryCapacity);
		bam = new CbmBam(1, 1);
	}

	@Override
	public byte[] getBlock(int track, int sector) throws CbmException {
		return new byte[0];
	}

	@Override
	protected DiskImage readImage(File file) throws CbmException {
		bam = new CbmBam(1, 1);
		readImage(file, DiskImageType.T64);
		int entryCapacity = Utility.getInt16(cbmDisk, 0x22);
		filesUsedCount = Utility.getInt16(cbmDisk, 0x24);
		initCbmFile(entryCapacity);
		return this;
	}

	private static final int HEADER_SIZE = 0x40;
	private static final int NAME_POS = 0x28;
	private static final int NAME_LENGTH = 24;
	private static final int MIN_CAPACITY = 30;

	/** One directory slot of the tape with the data of its program. */
	private static final class Entry {
		/** the 32 bytes of the directory entry, offset field not yet valid */
		byte[] raw = new byte[DIR_ENTRY_SIZE];
		/** program without load address */
		byte[] payload = new byte[0];
	}

	@Override
	public void readBAM() {
		var name = new StringBuilder();
		for (int i = 0; i < NAME_LENGTH && NAME_POS + i < cbmDisk.length; i++) {
			int c = cbmDisk[NAME_POS + i] & 0xff;
			name.append(c == 0 ? ' ' : Character.toUpperCase((char) Utility.PETSCII_TABLE[c]));
		}
		bam.setDiskName(Utility.trimTrailing(name.toString().replace('\u00a0', ' ')));
		bam.setDiskId(Utility.EMPTY);
		checkImageFormat();
	}

	private int capacity() {
		return cbmDisk != null && cbmDisk.length >= HEADER_SIZE ? Utility.getInt16(cbmDisk, 0x22) : 0;
	}

	/** @return length of the program of the entry at pos, without load address */
	private int payloadLength(int pos, int offset) {
		int start = Utility.getInt16(cbmDisk, pos + 0x02);
		int end = Utility.getInt16(cbmDisk, pos + 0x04);
		int len = end - start;
		if (len < 0 || (len == 0 && end == 0)) {
			// some tape tools leave the end address empty: the program then reaches up to the next one (or the end)
			int next = cbmDisk.length;
			int max = Math.max(capacity(), Utility.getInt16(cbmDisk, 0x24));
			for (int i = 0; i < max; i++) {
				int p = HEADER_SIZE + i * DIR_ENTRY_SIZE;
				if (p + DIR_ENTRY_SIZE <= cbmDisk.length && (cbmDisk[p] & 0xff) != 0) {
					int o = Utility.getInt32(cbmDisk, p + 0x08);
					if (o > offset && o < next) {
						next = o;
					}
				}
			}
			len = next - offset;
		}
		return Math.max(0, Math.min(len, cbmDisk.length - offset));
	}

	private boolean isValidEntry(int pos) {
		if (pos + DIR_ENTRY_SIZE > cbmDisk.length || (cbmDisk[pos] & 0xff) == 0) {
			return false;
		}
		int offset = Utility.getInt32(cbmDisk, pos + 0x08);
		return offset > 0 && offset <= cbmDisk.length;	// an empty file can sit at the very end
	}

	@Override
	public void readDirectory() {
		filesUsedCount = 0;
		int slots = Math.max(capacity(), Utility.getInt16(cbmDisk, 0x24));
		var found = new java.util.ArrayList<CbmFile>();
		for (int i = 0; i < slots; i++) {
			int pos = HEADER_SIZE + i * DIR_ENTRY_SIZE;
			if (!isValidEntry(pos)) {
				continue;
			}
			int loadStartAddr = Utility.getInt16(cbmDisk, pos + 0x02);
			int offset = Utility.getInt32(cbmDisk, pos + 0x08);
			int size = payloadLength(pos, offset);
			String name = Utility.trimTrailing(Utility.getString(cbmDisk, pos + 0x10, 16));
			var cf = new CbmFile(name, FileType.get(cbmDisk[pos + 0x01] & 0x07), i, i, offset, size);
			cf.setDirPosition(i);		// the slot of the entry, it stays the same when others are deleted
			cf.setNameAsBytes(Arrays.copyOfRange(cbmDisk, pos + 0x10, pos + 0x20));
			cf.setTrack(Utility.getInt16(cbmDisk, pos + 0x08));
			cf.setSector(Utility.getInt16(cbmDisk, pos + 0x0a));
			cf.setOffSet(offset);
			cf.setSizeInBytes(size);
			cf.setSizeInBlocks((size + 2 + DiskImage.BLOCK_SIZE - 3) / (DiskImage.BLOCK_SIZE - 2));
			cf.setFileClosed(true);
			cf.setFileLocked(false);
			cf.setFileScratched(false);
			cf.setLoadAddr(loadStartAddr);
			found.add(cf);
		}
		initCbmFile(found.size());
		for (int i = 0; i < found.size(); i++) {
			setCbmFile(i, found.get(i));
		}
		filesUsedCount = found.size();
	}

	/** @return the directory slots of the tape, null for an empty slot */
	private List<Entry> readEntries() {
		int slots = Math.max(capacity(), Utility.getInt16(cbmDisk, 0x24));
		var list = new java.util.ArrayList<Entry>();
		for (int i = 0; i < slots; i++) {
			int pos = HEADER_SIZE + i * DIR_ENTRY_SIZE;
			if (!isValidEntry(pos)) {
				list.add(null);
				continue;
			}
			var e = new Entry();
			int offset = Utility.getInt32(cbmDisk, pos + 0x08);
			e.raw = Arrays.copyOfRange(cbmDisk, pos, pos + DIR_ENTRY_SIZE);
			e.payload = Arrays.copyOfRange(cbmDisk, offset, offset + payloadLength(pos, offset));
			list.add(e);
		}
		return list;
	}

	/** Build the tape again from its directory slots: the data is stored without gaps. */
	private void writeEntries(List<Entry> slots) {
		int capacity = Math.max(slots.size(), capacity());
		int total = HEADER_SIZE + capacity * DIR_ENTRY_SIZE;
		int used = 0;
		for (var e : slots) {
			if (e != null) {
				total += e.payload.length;
				used++;
			}
		}
		byte[] out = new byte[total];
		Utility.copyBytes(cbmDisk, out, 0, 0, Math.min(HEADER_SIZE, cbmDisk.length));
		Utility.setInt16(out, 0x22, capacity);
		Utility.setInt16(out, 0x24, used);
		int cur = HEADER_SIZE + capacity * DIR_ENTRY_SIZE;
		for (int i = 0; i < slots.size(); i++) {
			var e = slots.get(i);
			if (e == null) {
				continue;
			}
			int pos = HEADER_SIZE + i * DIR_ENTRY_SIZE;
			Utility.copyBytes(e.raw, out, 0, pos, DIR_ENTRY_SIZE);
			Utility.setInt32(out, pos + 0x08, cur);
			int start = Utility.getInt16(out, pos + 0x02);
			Utility.setInt16(out, pos + 0x04, (start + e.payload.length) & 0xffff);
			Utility.copyBytes(e.payload, out, 0, cur, e.payload.length);
			cur += e.payload.length;
		}
		cbmDisk = out;
		filesUsedCount = used;
	}

	/** @return the name as the 16 bytes of a tape entry */
	private static byte[] tapeName(CbmFile cf) {
		var out = new byte[16];
		Arrays.fill(out, SPACE);
		String name = cf.getName() != null ? cf.getName() : Utility.EMPTY;
		for (int i = 0; i < 16 && i < name.length(); i++) {
			int c = name.charAt(i) & 0xff;
			out[i] = (byte) (c == 0 || c == 0xa0 ? SPACE : c);
		}
		return out;
	}

	@Override
	public boolean addDirectoryEntry(CbmFile cbmFile, int destTrack, int destSector, boolean isCopyFile, int lengthInBytes) {
		return saveFile(cbmFile, isCopyFile, new byte[Math.max(2, lengthInBytes)]);
	}

	@Override
	public byte[] getFileData(int number) throws CbmException {
		if (number < getCbmFileSize() && number >= 0) {
			var cf = getCbmFile(number);
			if (cf.getFileType() == FileType.DEL && cf.getName() == null) {
				feedbackStream.append("getFileData ["+number+"]: No data!\n");
				return null;
			}
			int dataStart = cf.getOffSet();
			int dataEnd = cf.getOffSet() + cf.getSizeInBytes();
			if (cbmDisk.length <  dataEnd || dataStart < 0) {
				throw new CbmException("T64 file ["+number+"] ends at 0x"+Integer.toHexString(dataEnd)+" outside image of size "+Integer.toHexString(cbmDisk.length)+'.');
			}
			// the T64 entry holds the program without its load address, the PRG file is two bytes longer
			byte[] data = new byte[cf.getSizeInBytes() + 2];
			data[0] = (byte) (cf.getLoadAddr() & 0xff);
			data[1] = (byte) ((cf.getLoadAddr() >>> 8) & 0xff);
			Utility.copyBytes(cbmDisk, data, dataStart, 2, cf.getSizeInBytes());
			return data;
		} else {
			throw new CbmException("T64 file number "+number+" does not exist.");
		}
	}

	@Override
	protected TrackSector saveFileData(byte[] saveData) {
		return new TrackSector(0,0);
	}

	/**
	 * Add a program to the tape.
	 * @param cbmFile name and type of the new file
	 * @param isCopyFile not used
	 * @param saveData the program as a PRG file, with its load address in the first two bytes
	 */
	@Override
	public boolean saveFile(CbmFile cbmFile, boolean isCopyFile, byte[] saveData) {
		if (saveData == null || saveData.length < 2) {
			feedbackStream.append("saveFile: No data!\n");
			return false;
		}
		var slots = readEntries();
		int slot = slots.indexOf(null);
		if (slot < 0) {
			slot = slots.size();
			slots.add(null);
		}
		var e = new Entry();
		int start = (saveData[0] & 0xff) | (saveData[1] & 0xff) << 8;
		e.payload = Arrays.copyOfRange(saveData, 2, saveData.length);
		e.raw[0] = 1;	// normal tape file
		FileType type = cbmFile.getFileType() == null || cbmFile.getFileType() == FileType.DEL ? FileType.PRG : cbmFile.getFileType();
		e.raw[1] = (byte) (0x80 | type.type);
		Utility.setInt16(e.raw, 0x02, start);
		Utility.copyBytes(tapeName(cbmFile), e.raw, 0, 0x10, 16);
		slots.set(slot, e);
		writeEntries(slots);
		feedbackStream.append("saveFile: Saved '" + cbmFile.getName() + "' in entry " + slot + ".\n");
		return true;
	}

	@Override
	public boolean saveNewImage(File file, String newDiskName, String newDiskID) {
		cbmDisk = new byte[HEADER_SIZE + MIN_CAPACITY * DIR_ENTRY_SIZE];
		Utility.setPaddedString(cbmDisk, 0x00, "C64S tape image file", 32);
		Arrays.fill(cbmDisk, 0x14, 0x20, (byte) 0);
		Utility.setInt16(cbmDisk, 0x20, 0x0101);	// version
		Utility.setInt16(cbmDisk, 0x22, MIN_CAPACITY);
		Utility.setInt16(cbmDisk, 0x24, 0);
		setDiskName(Utility.cbmFileName(newDiskName, DISK_NAME_LENGTH), Utility.EMPTY);
		initCbmFile(0);
		filesUsedCount = 0;
		return saveAs(file);
	}

	@Override
	public BamTrack[] getBamTable() {
		return new BamTrack[0];
	}

	@Override
	public int getSectorOffset(int track, int sector) {
		return 0;
	}

	/** Remove the program from the tape. The other entries keep their place and the data is packed. */
	@Override
	public void deleteFile(CbmFile cf) throws CbmException {
		int slot = cf.getDirPosition();
		var slots = readEntries();
		if (slot < 0 || slot >= slots.size() || slots.get(slot) == null) {
			feedbackStream.append("deleteFile [").append(slot).append("]: already deleted. ").append(cf.getName()).append('\n');
			return;
		}
		feedbackStream.append("deleteFile [").append(slot).append("]: ").append(cf.getName()).append('\n');
		slots.set(slot, null);
		writeEntries(slots);
	}

	@Override
	public Integer validate(List<ValidationError.Error> repairList) {
		feedbackStream.append("validate: not supported for T64 images.\n");
		return 0;
	}

	@Override
	public boolean isSectorFree(int track, int sector) {
		// No sectors on tape
		return false;
	}

	@Override
	public void markSectorFree(int track, int sector) {
		// No sectors on tape
	}

	@Override
	public void markSectorUsed(int track, int sector) {
		// No sectors on tape
	}

	/** Set the tape name (24 characters at offset $28). The disk ID does not exist on tape. */
	@Override
	protected void setDiskName(String newDiskName, String newDiskID) {
		feedbackStream.append("setDiskName('").append(newDiskName).append("')\n");
		for (int i = 0; i < NAME_LENGTH; i++) {
			int c = i < newDiskName.length() ? newDiskName.charAt(i) & 0xff : SPACE;
			cbmDisk[NAME_POS + i] = (byte) (c == 0xa0 ? SPACE : c);
		}
	}

	/** Set name and type of the entry in a directory slot: used for rename and change of type. The address and data position stay. */
	@Override
	protected void writeDirectoryEntry(CbmFile cbmFile, int dirEntryNumber) {
		int pos = HEADER_SIZE + dirEntryNumber * DIR_ENTRY_SIZE;
		if (dirEntryNumber < 0 || pos + DIR_ENTRY_SIZE > cbmDisk.length || (cbmDisk[pos] & 0xff) == 0) {
			return;
		}
		feedbackStream.append("T64.writeDirectoryEntry: " + dirEntryNumber + "\n");
		FileType type = cbmFile.getFileType() == null || cbmFile.getFileType() == FileType.DEL ? FileType.PRG : cbmFile.getFileType();
		cbmDisk[pos + 0x01] = (byte) (0x80 | type.type);
		Utility.copyBytes(tapeName(cbmFile), cbmDisk, 0, pos + 0x10, 16);
	}

	/** Swap two entries of the tape directory, with their data position. */
	@Override
	public void switchFileLocations(CbmFile cbmFile1, CbmFile cbmFile2) {
		int slot1 = cbmFile1.getDirPosition();
		int slot2 = cbmFile2.getDirPosition();
		int pos1 = HEADER_SIZE + slot1 * DIR_ENTRY_SIZE;
		int pos2 = HEADER_SIZE + slot2 * DIR_ENTRY_SIZE;
		if (slot1 < 0 || slot2 < 0 || pos1 + DIR_ENTRY_SIZE > cbmDisk.length || pos2 + DIR_ENTRY_SIZE > cbmDisk.length) {
			return;
		}
		byte[] tmp = Arrays.copyOfRange(cbmDisk, pos1, pos1 + DIR_ENTRY_SIZE);
		Utility.copyBytes(cbmDisk, cbmDisk, pos2, pos1, DIR_ENTRY_SIZE);
		Utility.copyBytes(tmp, cbmDisk, 0, pos2, DIR_ENTRY_SIZE);
		cbmFile1.setDirPosition(slot2);
		cbmFile2.setDirPosition(slot1);
	}

	@Override
	public int getNextSector(int track, int sector) {
		return sector;
	}

	@Override
	public TrackSector getSector(int offset) {
		return null;
	}

	@Override
	public int getBlocksFree() {
		return DEFAULT_ZERO;
	}

	@Override
	public int getFirstSector() {
		return DEFAULT_ZERO;
	}

	@Override
	public int getMaxSectors(int trackNumber) {
		return DEFAULT_ZERO;
	}

	@Override
	public int getTrackCount() {
		return DEFAULT_ZERO;
	}

	@Override
	public int getMaxSectorCount() {
		return DEFAULT_ZERO;
	}
}
