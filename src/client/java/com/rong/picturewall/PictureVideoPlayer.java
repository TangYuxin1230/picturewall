package com.rong.picturewall;

import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import org.jcodec.api.FrameGrab;
import org.jcodec.api.PictureWithMetadata;
import org.jcodec.api.specific.AVCMP4Adaptor;
import org.jcodec.api.specific.ContainerAdaptor;
import org.jcodec.api.specific.GenericAdaptor;
import org.jcodec.codecs.mpeg4.mp4.EsdsBox;
import org.jcodec.codecs.mpeg12.MPEGDecoder;
import org.jcodec.codecs.mpeg4.MPEG4Decoder;
import org.jcodec.codecs.prores.ProresDecoder;
import org.jcodec.common.Codec;
import org.jcodec.common.DemuxerTrack;
import org.jcodec.common.DemuxerTrackMeta;
import org.jcodec.common.SeekableDemuxerTrack;
import org.jcodec.common.VideoCodecMeta;
import org.jcodec.common.VideoDecoder;
import org.jcodec.common.io.ByteBufferSeekableByteChannel;
import org.jcodec.common.io.NIOUtils;
import org.jcodec.common.io.SeekableByteChannel;
import org.jcodec.common.model.Packet;
import org.jcodec.common.model.Picture;
import org.jcodec.common.model.Size;
import org.jcodec.scale.AWTUtil;
import org.jcodec.containers.mp4.BoxUtil;
import org.jcodec.containers.mp4.boxes.Box.LeafBox;
import org.jcodec.containers.mp4.boxes.NodeBox;
import org.jcodec.containers.mp4.boxes.SampleEntry;
import org.jcodec.containers.mp4.demuxer.AbstractMP4DemuxerTrack;
import org.jcodec.containers.mp4.demuxer.MP4Demuxer;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

final class PictureVideoPlayer {
	static final int MAX_VIDEO_BYTES = 50 * 1024 * 1024;
	static final int MAX_VIDEO_DIMENSION = 1920;
	static final long MAX_VIDEO_PIXELS = 2_073_600L;
	private static final double MAX_VIDEO_DURATION_SECONDS = 300.0;
	private static final long MIN_FRAME_INTERVAL_NANOS = 33_333_333L;
	private static final int FRAME_BUFFER_COUNT = 3;

	private final byte[] data;
	private final Metadata metadata;
	private final String streamUrl;
	private final ArrayBlockingQueue<ByteBuffer> frames = new ArrayBlockingQueue<>(2);
	private final ArrayBlockingQueue<ByteBuffer> reusableFrames = new ArrayBlockingQueue<>(FRAME_BUFFER_COUNT);
	private volatile boolean running;
	private volatile NativeImageBackedTexture texture;
	private volatile FfmpegHardwareDecoder hardwareDecoder;
	private NativeImage initialFrame;
	private Decoder decoder;
	private double initialTimestamp;

	private PictureVideoPlayer(byte[] data, Metadata metadata, Decoder decoder,
			NativeImage initialFrame, double initialTimestamp) {
		this(data, metadata, decoder, initialFrame, initialTimestamp, null, null);
	}

	private PictureVideoPlayer(byte[] data, Metadata metadata, Decoder decoder,
			NativeImage initialFrame, double initialTimestamp, String streamUrl,
			FfmpegHardwareDecoder hardwareDecoder) {
		this.data = data;
		this.metadata = metadata;
		this.streamUrl = streamUrl;
		this.decoder = decoder;
		this.initialFrame = initialFrame;
		this.initialTimestamp = initialTimestamp;
		this.hardwareDecoder = hardwareDecoder;
	}

	static boolean isMp4(byte[] data) {
		return data.length >= 12 && data[4] == 'f' && data[5] == 't'
				&& data[6] == 'y' && data[7] == 'p';
	}

	static Metadata validate(byte[] data) throws IOException {
		if (!isMp4(data)) {
			throw new IOException("Only MP4 video files are supported");
		}
		if (data.length > MAX_VIDEO_BYTES) {
			throw new IOException("Video file exceeds the 50 MiB limit");
		}
		Decoder decoder = openDecoder(data);
		try {
			return readMetadata(decoder.grab);
		} catch (RuntimeException exception) {
			throw new IOException("Could not inspect MP4 video metadata", exception);
		} finally {
			closeDecoder(decoder);
		}
	}

	static PictureVideoPlayer open(byte[] data) throws IOException {
		if (!isMp4(data) || data.length > MAX_VIDEO_BYTES) {
			throw new IOException("Invalid or oversized MP4 video");
		}
		Decoder decoder = openDecoder(data);
		NativeImage initialFrame = null;
		try {
			Metadata metadata = readMetadata(decoder.grab);
			PictureWithMetadata first = decoder.grab.getNativeFrameWithMetadata();
			if (first == null) {
				throw new IOException("MP4 video contains no decodable frames");
			}
			initialFrame = toNativeImage(first.getPicture());
			if (initialFrame.getWidth() != metadata.width || initialFrame.getHeight() != metadata.height) {
				throw new IOException("Initial video frame dimensions do not match the video metadata");
			}
			validateDimensions(initialFrame.getWidth(), initialFrame.getHeight());
			return new PictureVideoPlayer(data, metadata, decoder, initialFrame, first.getTimestamp());
		} catch (IOException exception) {
			if (initialFrame != null) {
				initialFrame.close();
			}
			closeDecoder(decoder);
			throw exception;
		} catch (RuntimeException exception) {
			if (initialFrame != null) {
				initialFrame.close();
			}
			closeDecoder(decoder);
			throw new IOException("Could not decode the first MP4 frame", exception);
		}
	}

	static PictureVideoPlayer openStream(String source) throws IOException {
		Metadata metadata = FfmpegHardwareDecoder.probeStream(source);
		int frameBytes;
		try {
			frameBytes = Math.multiplyExact(Math.multiplyExact(metadata.width(), metadata.height()), 3);
		} catch (ArithmeticException exception) {
			throw new IOException("Video stream dimensions exceed the supported limits", exception);
		}

		IOException hardwareFailure;
		try {
			return openStream(source, metadata, frameBytes, true);
		} catch (IOException exception) {
			hardwareFailure = exception;
		}
		try {
			return openStream(source, metadata, frameBytes, false);
		} catch (IOException exception) {
			exception.addSuppressed(hardwareFailure);
			throw exception;
		}
	}

	private static PictureVideoPlayer openStream(String source, Metadata metadata, int frameBytes,
			boolean useHardwareAcceleration) throws IOException {
		FfmpegHardwareDecoder streamDecoder = FfmpegHardwareDecoder.openStream(
				source, metadata, useHardwareAcceleration);
		NativeImage initialFrame = null;
		try {
			ByteBuffer frame = ByteBuffer.allocateDirect(frameBytes);
			if (!streamDecoder.readFrame(frame)) {
				streamDecoder.verifyExit();
				throw new IOException("FFmpeg did not receive a video frame from the stream");
			}
			initialFrame = toNativeImage(frame, metadata.width(), metadata.height());
			return new PictureVideoPlayer(null, metadata, null, initialFrame, 0.0, source, streamDecoder);
		} catch (IOException | RuntimeException exception) {
			if (initialFrame != null) {
				initialFrame.close();
			}
			streamDecoder.close();
			if (exception instanceof IOException ioException) {
				throw ioException;
			}
			throw new IOException("Could not decode the first video stream frame", exception);
		}
	}

	private static Metadata readMetadata(FrameGrab grab) throws IOException {
		DemuxerTrack videoTrack = grab.getVideoTrack();
		DemuxerTrackMeta track = videoTrack.getMeta();
		if (!isSupportedCodec(videoTrack)) {
			throw new IOException("MP4 video uses an unsupported codec");
		}
		double duration = track.getTotalDuration();
		VideoCodecMeta codec = track.getVideoCodecMeta();
		Size size = codec == null ? null : codec.getSize();
		if (size == null || !Double.isFinite(duration) || duration <= 0
				|| duration > MAX_VIDEO_DURATION_SECONDS) {
			throw new IOException("Video duration or dimensions are not supported");
		}
		validateDimensions(size.getWidth(), size.getHeight());
		return new Metadata(size.getWidth(), size.getHeight(), duration);
	}

	private static void validateDimensions(int width, int height) throws IOException {
		if (width < 1 || height < 1 || width > MAX_VIDEO_DIMENSION || height > MAX_VIDEO_DIMENSION
				|| (long) width * height > MAX_VIDEO_PIXELS) {
			throw new IOException("Video dimensions exceed the supported 1920-pixel side or pixel limits");
		}
	}

	private static Decoder openDecoder(byte[] data) throws IOException {
		SeekableByteChannel channel = ByteBufferSeekableByteChannel.readFromByteBuffer(ByteBuffer.wrap(data));
		try {
			MP4Demuxer demuxer = MP4Demuxer.createMP4Demuxer(channel);
			DemuxerTrack videoTrack = demuxer.getVideoTrack();
			if (!(videoTrack instanceof SeekableDemuxerTrack seekableTrack)) {
				throw new IOException("MP4 video track is missing or cannot be read");
			}
			ContainerAdaptor codecAdaptor = createCodecAdaptor(seekableTrack);
			return new Decoder(channel, new FrameGrab(seekableTrack, codecAdaptor));
		} catch (IOException | RuntimeException exception) {
			closeChannel(channel);
			throw new IOException("Could not read the MP4 video stream", exception);
		}
	}

	private static ContainerAdaptor createCodecAdaptor(SeekableDemuxerTrack videoTrack) throws IOException {
		Codec codec = getCodec(videoTrack);
		if (codec == Codec.H264) {
			return new AVCMP4Adaptor(videoTrack.getMeta());
		}
		if (codec == Codec.MPEG4) {
			VideoDecoder decoder = new MPEG4Decoder();
			ByteBuffer codecPrivate = getMpeg4CodecPrivate(videoTrack);
			return new GenericAdaptor(decoder) {
				private boolean firstFrame = true;

				@Override
				public Picture decodeFrame(Packet packet, byte[][] buffer) {
					ByteBuffer frameData = packet.getData();
					if (firstFrame) {
						firstFrame = false;
						if (codecPrivate != null && codecPrivate.hasRemaining()) {
							frameData = NIOUtils.combineBuffers(
									java.util.List.of(codecPrivate.duplicate(), frameData));
						}
					}
					return decoder.decodeFrame(frameData, buffer);
				}
			};
		}
		if (codec == Codec.MPEG2) {
			return new GenericAdaptor(new MPEGDecoder());
		}
		if (codec == Codec.PRORES) {
			return new GenericAdaptor(new ProresDecoder());
		}
		throw new IOException("Unsupported MP4 video codec: " + codec);
	}

	private static ByteBuffer getMpeg4CodecPrivate(SeekableDemuxerTrack videoTrack) {
		if (!(videoTrack instanceof AbstractMP4DemuxerTrack mp4Track)
				|| mp4Track.getSampleEntries().length == 0) {
			return null;
		}
		SampleEntry sampleEntry = mp4Track.getSampleEntries()[0];
		LeafBox esds = NodeBox.findFirst(sampleEntry, LeafBox.class, "esds");
		if (esds == null) {
			esds = NodeBox.findFirstPath(sampleEntry, LeafBox.class, new String[] { null, "esds" });
		}
		return esds == null ? null : BoxUtil.as(EsdsBox.class, esds).getStreamInfo();
	}

	private static Codec getCodec(DemuxerTrack videoTrack) {
		Codec codec = videoTrack.getMeta().getCodec();
		if (codec != null || !(videoTrack instanceof AbstractMP4DemuxerTrack mp4Track)
				|| mp4Track.getSampleEntries().length == 0) {
			return codec;
		}
		String fourcc = mp4Track.getSampleEntries()[0].getFourcc();
		codec = Codec.codecByFourcc(fourcc);
		if (codec != null) {
			return codec;
		}
		if ("mp4v".equals(fourcc)) {
			return Codec.MPEG4;
		}
		if ("mp2v".equals(fourcc)) {
			return Codec.MPEG2;
		}
		return null;
	}

	private static boolean isSupportedCodec(DemuxerTrack videoTrack) {
		Codec codec = getCodec(videoTrack);
		return codec == Codec.H264 || codec == Codec.MPEG4 || codec == Codec.MPEG2 || codec == Codec.PRORES;
	}

	private static NativeImage toNativeImage(Picture picture) throws IOException {
		BufferedImage buffered = AWTUtil.toBufferedImage(picture);
		NativeImage nativeImage = null;
		try {
			nativeImage = new NativeImage(buffered.getWidth(), buffered.getHeight(), false);
			copyPixels(buffered, nativeImage);
			return nativeImage;
		} catch (IOException | RuntimeException exception) {
			if (nativeImage != null) {
				nativeImage.close();
			}
			throw exception;
		} finally {
			buffered.flush();
		}
	}

	private static NativeImage toNativeImage(ByteBuffer frame, int width, int height) throws IOException {
		int byteCount = Math.multiplyExact(Math.multiplyExact(width, height), 3);
		if (frame.remaining() != byteCount) {
			throw new IOException("Decoded video stream frame has an unexpected size");
		}
		byte[] pixels = new byte[byteCount];
		frame.duplicate().get(pixels);
		NativeImage nativeImage = new NativeImage(width, height, false);
		try {
			for (int y = 0, offset = 0; y < height; y++) {
				for (int x = 0; x < width; x++, offset += 3) {
					int blue = pixels[offset] & 0xFF;
					int green = pixels[offset + 1] & 0xFF;
					int red = pixels[offset + 2] & 0xFF;
					nativeImage.setColor(x, y, 0xFF000000 | (blue << 16) | (green << 8) | red);
				}
			}
			return nativeImage;
		} catch (RuntimeException exception) {
			nativeImage.close();
			throw exception;
		}
	}

	private static void copyPixels(BufferedImage buffered, NativeImage nativeImage) throws IOException {
		if (buffered.getWidth() != nativeImage.getWidth() || buffered.getHeight() != nativeImage.getHeight()) {
			throw new IOException("Video frame dimensions changed during playback");
		}
		if (!(buffered.getRaster().getDataBuffer() instanceof DataBufferByte dataBuffer)) {
			throw new IOException("Unsupported decoded video frame format");
		}
		int width = buffered.getWidth();
		int height = buffered.getHeight();
		byte[] pixels = dataBuffer.getData();
		if (pixels.length < (long) width * height * 3) {
			throw new IOException("Decoded video frame is incomplete");
		}
		for (int y = 0, offset = 0; y < height; y++) {
			for (int x = 0; x < width; x++, offset += 3) {
				int blue = pixels[offset] & 0xFF;
				int green = pixels[offset + 1] & 0xFF;
				int red = pixels[offset + 2] & 0xFF;
				nativeImage.setColor(x, y, 0xFF000000 | (blue << 16) | (green << 8) | red);
			}
		}
	}

	private void copyPixels(BufferedImage buffered, ByteBuffer frame) throws IOException {
		if (buffered.getWidth() != metadata.width || buffered.getHeight() != metadata.height) {
			throw new IOException("Video frame dimensions changed during playback");
		}
		if (!(buffered.getRaster().getDataBuffer() instanceof DataBufferByte dataBuffer)) {
			throw new IOException("Unsupported decoded video frame format");
		}
		int byteCount = Math.multiplyExact(Math.multiplyExact(buffered.getWidth(), buffered.getHeight()), 3);
		byte[] pixels = dataBuffer.getData();
		if (pixels.length < byteCount || frame.capacity() < byteCount) {
			throw new IOException("Decoded video frame is incomplete");
		}
		frame.clear();
		frame.put(pixels, 0, byteCount);
		frame.flip();
	}

	private static void closeDecoder(Decoder decoder) {
		if (decoder != null) {
			closeChannel(decoder.channel);
		}
	}

	private static void closeChannel(SeekableByteChannel channel) {
		try {
			channel.close();
		} catch (IOException exception) {
			PictureWallMod.LOGGER.debug("Could not close a video decoder channel", exception);
		}
	}

	Metadata metadata() {
		return metadata;
	}

	NativeImage takeInitialFrame() {
		NativeImage frame = initialFrame;
		initialFrame = null;
		return frame;
	}

	void attachTexture(NativeImageBackedTexture texture) {
		this.texture = texture;
	}

	NativeImageBackedTexture texture() {
		return texture;
	}

	long reservedMemoryBytes() {
		return (long) metadata.width * metadata.height * (FRAME_BUFFER_COUNT * 3L + 8L);
	}

	void prepareFrameBuffers() {
		int allocated = 0;
		try {
			int frameBytes = Math.multiplyExact(Math.multiplyExact(metadata.width, metadata.height), 3);
			while (allocated < FRAME_BUFFER_COUNT) {
				reusableFrames.add(ByteBuffer.allocateDirect(frameBytes));
				allocated++;
			}
		} catch (RuntimeException exception) {
			drainReusableFrames();
			throw exception;
		}
	}

	void start(Runnable onStopped) {
		running = true;
		PictureWallThreads.execute(() -> {
			try {
				play();
			} catch (IOException | RuntimeException exception) {
				if (running) {
					PictureWallMod.LOGGER.warn("Video playback stopped", exception);
				}
			} finally {
				running = false;
				closeDecoder(decoder);
				FfmpegHardwareDecoder activeHardwareDecoder = hardwareDecoder;
				if (activeHardwareDecoder != null) {
					activeHardwareDecoder.close();
				}
				drainFrames();
				onStopped.run();
			}
		});
	}

	private void play() throws IOException {
		if (streamUrl != null) {
			playStream();
			return;
		}
		try {
			playWithHardwareDecoder();
		} catch (IOException exception) {
			if (!running) {
				return;
			}
			PictureWallMod.LOGGER.warn("GPU video decoding is unavailable; falling back to JCodec", exception);
			playWithSoftwareDecoder();
		}
	}

	private void playStream() throws IOException {
		boolean useHardwareAcceleration = hardwareDecoder != null
				&& hardwareDecoder.usesHardwareAcceleration();
		while (running) {
			try {
				playWithHardwareDecoder();
				if (running) {
					throw new IOException("FFmpeg video stream stopped unexpectedly");
				}
			} catch (IOException exception) {
				if (!running) {
					return;
				}
				boolean streamEnded = exception instanceof VideoStreamEndedException;
				if (streamEnded) {
					PictureWallMod.LOGGER.debug("Video stream ended; reconnecting");
				} else {
					PictureWallMod.LOGGER.warn("Video stream playback failed; reconnecting", exception);
				}
				if (useHardwareAcceleration && !streamEnded) {
					PictureWallMod.LOGGER.warn(
							"Retrying the video stream with FFmpeg software decoding after a GPU decode failure");
					useHardwareAcceleration = false;
				}
				waitUntil(System.nanoTime() + TimeUnit.SECONDS.toNanos(2));
				if (!running) {
					return;
				}
				try {
					hardwareDecoder = FfmpegHardwareDecoder.openStream(
							streamUrl, metadata, useHardwareAcceleration);
				} catch (IOException reconnectException) {
					hardwareDecoder = null;
					PictureWallMod.LOGGER.warn("Could not reconnect to the video stream", reconnectException);
				}
			}
		}
	}

	private void playWithHardwareDecoder() throws IOException {
		long playbackStartNanos = System.nanoTime();
		long decodedFrames = 0;
		FfmpegHardwareDecoder currentDecoder = hardwareDecoder;
		if (currentDecoder == null) {
			currentDecoder = FfmpegHardwareDecoder.open(data, metadata);
		}
		hardwareDecoder = currentDecoder;
		try {
			while (running) {
				ByteBuffer frame = takeReusableFrame();
				if (frame == null) {
					return;
				}
				boolean decoded;
				try {
					decoded = currentDecoder.readFrame(frame);
				} catch (IOException exception) {
					releaseFrame(frame);
					throw exception;
				}
				if (!decoded) {
					releaseFrame(frame);
					if (!running) {
						return;
					}
					currentDecoder.verifyExit();
					if (streamUrl == null) {
						throw new IOException("FFmpeg hardware decoder stopped unexpectedly");
					}
					throw new VideoStreamEndedException();
				}
				waitUntil(playbackStartNanos + decodedFrames * MIN_FRAME_INTERVAL_NANOS);
				if (!running) {
					releaseFrame(frame);
					return;
				}
				publishFrame(frame);
				decodedFrames++;
			}
		} finally {
			if (hardwareDecoder == currentDecoder) {
				hardwareDecoder = null;
			}
			currentDecoder.close();
		}
	}

	private void playWithSoftwareDecoder() throws IOException {
		Decoder currentDecoder = decoder;
		double loopStartTimestamp = initialTimestamp;
		long loopStartNanos = System.nanoTime();
		long lastFrameDeadline = loopStartNanos;
		PictureWithMetadata frame = currentDecoder.grab.getNativeFrameWithMetadata();

		while (running) {
			if (frame == null) {
				long loopEnd = loopStartNanos + (long) (metadata.duration * 1_000_000_000L);
				waitUntil(loopEnd);
				closeDecoder(currentDecoder);
				currentDecoder = openDecoder(data);
				decoder = currentDecoder;
				frame = currentDecoder.grab.getNativeFrameWithMetadata();
				if (frame == null) {
					throw new IOException("MP4 video contains no decodable frames");
				}
				loopStartTimestamp = frame.getTimestamp();
				loopStartNanos = System.nanoTime();
				lastFrameDeadline = loopStartNanos;
			}

			long deadline = loopStartNanos
					+ Math.max(0L, (long) ((frame.getTimestamp() - loopStartTimestamp) * 1_000_000_000L));
			if (deadline - lastFrameDeadline < MIN_FRAME_INTERVAL_NANOS) {
				frame = currentDecoder.grab.getNativeFrameWithMetadata();
				continue;
			}
			waitUntil(deadline);
			if (!running) {
				break;
			}
			ByteBuffer decoded = takeReusableFrame();
			if (decoded == null) {
				break;
			}
			try {
				BufferedImage buffered = AWTUtil.toBufferedImage(frame.getPicture());
				try {
					copyPixels(buffered, decoded);
				} finally {
					buffered.flush();
				}
			} catch (IOException | RuntimeException exception) {
				releaseFrame(decoded);
				throw exception;
			}
			publishFrame(decoded);
			lastFrameDeadline = deadline;
			frame = currentDecoder.grab.getNativeFrameWithMetadata();
		}
	}

	private ByteBuffer takeReusableFrame() {
		while (running) {
			try {
				ByteBuffer frame = reusableFrames.poll(100, TimeUnit.MILLISECONDS);
				if (frame != null) {
					return frame;
				}
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				running = false;
			}
		}
		return null;
	}

	private void waitUntil(long deadline) {
		while (running) {
			long remaining = deadline - System.nanoTime();
			if (remaining <= 0) {
				return;
			}
			try {
				Thread.sleep(Math.max(1, Math.min(50, remaining / 1_000_000)));
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				running = false;
			}
		}
	}

	private synchronized void publishFrame(ByteBuffer image) {
		if (!running) {
			return;
		}
		if (frames.offer(image)) {
			return;
		}
		ByteBuffer discarded = frames.poll();
		if (discarded != null) {
			recycleFrame(discarded);
		}
		if (!frames.offer(image)) {
			recycleFrame(image);
		}
	}

	synchronized ByteBuffer pollLatestFrame() {
		ByteBuffer latest = frames.poll();
		if (latest == null) {
			return null;
		}
		ByteBuffer next;
		while ((next = frames.poll()) != null) {
			recycleFrame(latest);
			latest = next;
		}
		return latest;
	}

	synchronized void releaseFrame(ByteBuffer frame) {
		recycleFrame(frame);
	}

	private void recycleFrame(ByteBuffer frame) {
		if (running) {
			reusableFrames.offer(frame);
		}
	}

	void close() {
		running = false;
		FfmpegHardwareDecoder hardwareDecoder = this.hardwareDecoder;
		if (hardwareDecoder != null) {
			hardwareDecoder.close();
		}
		if (initialFrame != null) {
			initialFrame.close();
			initialFrame = null;
		}
		drainFrames();
	}

	private synchronized void drainFrames() {
		frames.clear();
		drainReusableFrames();
	}

	private void drainReusableFrames() {
		reusableFrames.clear();
	}

	record Metadata(int width, int height, double duration) {
	}

	private record Decoder(SeekableByteChannel channel, FrameGrab grab) {
	}

	private static final class VideoStreamEndedException extends IOException {
		private VideoStreamEndedException() {
			super("Video stream ended; reconnecting");
		}
	}
}
