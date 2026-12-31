package com.rong.picturewall;

import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.jcodec.api.FrameGrab;
import org.jcodec.api.PictureWithMetadata;
import org.jcodec.api.specific.AVCMP4Adaptor;
import org.jcodec.api.specific.ContainerAdaptor;
import org.jcodec.api.specific.GenericAdaptor;
import org.jcodec.codecs.mpeg12.MPEGDecoder;
import org.jcodec.codecs.mpeg4.MPEG4Decoder;
import org.jcodec.codecs.mpeg4.mp4.EsdsBox;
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
import org.jcodec.containers.mp4.BoxUtil;
import org.jcodec.containers.mp4.boxes.NodeBox;
import org.jcodec.containers.mp4.boxes.SampleEntry;
import org.jcodec.containers.mp4.boxes.Box.LeafBox;
import org.jcodec.containers.mp4.demuxer.AbstractMP4DemuxerTrack;
import org.jcodec.containers.mp4.demuxer.MP4Demuxer;
import org.jcodec.scale.AWTUtil;

final class PictureVideoPlayer {
   static final int MAX_VIDEO_BYTES = 52428800;
   static final int MAX_VIDEO_DIMENSION = 1920;
   static final long MAX_VIDEO_PIXELS = 2073600L;
   private static final double MAX_VIDEO_DURATION_SECONDS = 300.0;
   private static final long MIN_FRAME_INTERVAL_NANOS = 33333333L;
   private static final int FRAME_BUFFER_COUNT = 3;
   private final byte[] data;
   private final PictureVideoPlayer.Metadata metadata;
   private final String streamUrl;
   private final ArrayBlockingQueue<ByteBuffer> frames = new ArrayBlockingQueue<>(2);
   private final ArrayBlockingQueue<ByteBuffer> reusableFrames = new ArrayBlockingQueue<>(3);
   private volatile boolean running;
   private volatile DynamicTexture texture;
   private volatile FfmpegHardwareDecoder hardwareDecoder;
   private NativeImage initialFrame;
   private PictureVideoPlayer.Decoder decoder;
   private double initialTimestamp;

   private PictureVideoPlayer(
      byte[] data, PictureVideoPlayer.Metadata metadata, PictureVideoPlayer.Decoder decoder, NativeImage initialFrame, double initialTimestamp
   ) {
      this(data, metadata, decoder, initialFrame, initialTimestamp, null, null);
   }

   private PictureVideoPlayer(
      byte[] data,
      PictureVideoPlayer.Metadata metadata,
      PictureVideoPlayer.Decoder decoder,
      NativeImage initialFrame,
      double initialTimestamp,
      String streamUrl,
      FfmpegHardwareDecoder hardwareDecoder
   ) {
      this.data = data;
      this.metadata = metadata;
      this.streamUrl = streamUrl;
      this.decoder = decoder;
      this.initialFrame = initialFrame;
      this.initialTimestamp = initialTimestamp;
      this.hardwareDecoder = hardwareDecoder;
   }

   static boolean isMp4(byte[] data) {
      return data.length >= 12 && data[4] == 102 && data[5] == 116 && data[6] == 121 && data[7] == 112;
   }

   static PictureVideoPlayer.Metadata validate(byte[] data) throws IOException {
      if (!isMp4(data)) {
         throw new IOException("Only MP4 video files are supported");
      } else if (data.length > 52428800) {
         throw new IOException("Video file exceeds the 50 MiB limit");
      } else {
         PictureVideoPlayer.Decoder decoder = openDecoder(data);

         PictureVideoPlayer.Metadata exception;
         try {
            exception = readMetadata(decoder.grab);
         } catch (RuntimeException var6) {
            throw new IOException("Could not inspect MP4 video metadata", var6);
         } finally {
            closeDecoder(decoder);
         }

         return exception;
      }
   }

   static PictureVideoPlayer open(byte[] data) throws IOException {
      if (isMp4(data) && data.length <= 52428800) {
         PictureVideoPlayer.Decoder decoder = openDecoder(data);
         NativeImage initialFrame = null;

         try {
            PictureVideoPlayer.Metadata metadata = readMetadata(decoder.grab);
            PictureWithMetadata first = decoder.grab.getNativeFrameWithMetadata();
            if (first == null) {
               throw new IOException("MP4 video contains no decodable frames");
            } else {
               initialFrame = toNativeImage(first.getPicture());
               if (initialFrame.getWidth() == metadata.width && initialFrame.getHeight() == metadata.height) {
                  validateDimensions(initialFrame.getWidth(), initialFrame.getHeight());
                  return new PictureVideoPlayer(data, metadata, decoder, initialFrame, first.getTimestamp());
               } else {
                  throw new IOException("Initial video frame dimensions do not match the video metadata");
               }
            }
         } catch (IOException var5) {
            if (initialFrame != null) {
               initialFrame.close();
            }

            closeDecoder(decoder);
            throw var5;
         } catch (RuntimeException var6) {
            if (initialFrame != null) {
               initialFrame.close();
            }

            closeDecoder(decoder);
            throw new IOException("Could not decode the first MP4 frame", var6);
         }
      } else {
         throw new IOException("Invalid or oversized MP4 video");
      }
   }

   static PictureVideoPlayer openStream(String source) throws IOException {
      PictureVideoPlayer.Metadata metadata = FfmpegHardwareDecoder.probeStream(source);

      int frameBytes;
      try {
         frameBytes = Math.multiplyExact(Math.multiplyExact(metadata.width(), metadata.height()), 3);
      } catch (ArithmeticException var7) {
         throw new IOException("Video stream dimensions exceed the supported limits", var7);
      }

      try {
         return openStream(source, metadata, frameBytes, true);
      } catch (IOException var6) {
         try {
            return openStream(source, metadata, frameBytes, false);
         } catch (IOException var5) {
            var5.addSuppressed(var6);
            throw var5;
         }
      }
   }

   private static PictureVideoPlayer openStream(String source, PictureVideoPlayer.Metadata metadata, int frameBytes, boolean useHardwareAcceleration) throws IOException {
      FfmpegHardwareDecoder streamDecoder = FfmpegHardwareDecoder.openStream(source, metadata, useHardwareAcceleration);
      NativeImage initialFrame = null;

      try {
         ByteBuffer frame = ByteBuffer.allocateDirect(frameBytes);
         if (!streamDecoder.readFrame(frame)) {
            streamDecoder.verifyExit();
            throw new IOException("FFmpeg did not receive a video frame from the stream");
         } else {
            initialFrame = toNativeImage(frame, metadata.width(), metadata.height());
            return new PictureVideoPlayer(null, metadata, null, initialFrame, 0.0, source, streamDecoder);
         }
      } catch (RuntimeException | IOException var8) {
         if (initialFrame != null) {
            initialFrame.close();
         }

         streamDecoder.close();
         if (var8 instanceof IOException ioException) {
            throw ioException;
         } else {
            throw new IOException("Could not decode the first video stream frame", var8);
         }
      }
   }

   private static PictureVideoPlayer.Metadata readMetadata(FrameGrab grab) throws IOException {
      DemuxerTrack videoTrack = grab.getVideoTrack();
      DemuxerTrackMeta track = videoTrack.getMeta();
      if (!isSupportedCodec(videoTrack)) {
         throw new IOException("MP4 video uses an unsupported codec");
      } else {
         double duration = track.getTotalDuration();
         VideoCodecMeta codec = track.getVideoCodecMeta();
         Size size = codec == null ? null : codec.getSize();
         if (size != null && Double.isFinite(duration) && !(duration <= 0.0) && !(duration > 300.0)) {
            validateDimensions(size.getWidth(), size.getHeight());
            return new PictureVideoPlayer.Metadata(size.getWidth(), size.getHeight(), duration);
         } else {
            throw new IOException("Video duration or dimensions are not supported");
         }
      }
   }

   private static void validateDimensions(int width, int height) throws IOException {
      if (width < 1 || height < 1 || width > 1920 || height > 1920 || (long)width * (long)height > 2073600L) {
         throw new IOException("Video dimensions exceed the supported 1920-pixel side or pixel limits");
      }
   }

   private static PictureVideoPlayer.Decoder openDecoder(byte[] data) throws IOException {
      SeekableByteChannel channel = ByteBufferSeekableByteChannel.readFromByteBuffer(ByteBuffer.wrap(data));

      try {
         MP4Demuxer demuxer = MP4Demuxer.createMP4Demuxer(channel);
         if (demuxer.getVideoTrack() instanceof SeekableDemuxerTrack seekableTrack) {
            ContainerAdaptor codecAdaptor = createCodecAdaptor(seekableTrack);
            return new PictureVideoPlayer.Decoder(channel, new FrameGrab(seekableTrack, codecAdaptor));
         } else {
            throw new IOException("MP4 video track is missing or cannot be read");
         }
      } catch (RuntimeException | IOException var6) {
         closeChannel(channel);
         throw new IOException("Could not read the MP4 video stream", var6);
      }
   }

   private static ContainerAdaptor createCodecAdaptor(SeekableDemuxerTrack videoTrack) throws IOException {
      Codec codec = getCodec(videoTrack);
      if (codec == Codec.H264) {
         return new AVCMP4Adaptor(videoTrack.getMeta());
      } else if (codec == Codec.MPEG4) {
         final VideoDecoder decoder = new MPEG4Decoder();
         final ByteBuffer codecPrivate = getMpeg4CodecPrivate(videoTrack);
         return new GenericAdaptor(decoder) {
            private boolean firstFrame = true;

            public Picture decodeFrame(Packet packet, byte[][] buffer) {
               ByteBuffer frameData = packet.getData();
               if (this.firstFrame) {
                  this.firstFrame = false;
                  if (codecPrivate != null && codecPrivate.hasRemaining()) {
                     frameData = NIOUtils.combineBuffers(List.of(codecPrivate.duplicate(), frameData));
                  }
               }

               return decoder.decodeFrame(frameData, buffer);
            }
         };
      } else if (codec == Codec.MPEG2) {
         return new GenericAdaptor(new MPEGDecoder());
      } else if (codec == Codec.PRORES) {
         return new GenericAdaptor(new ProresDecoder());
      } else {
         throw new IOException("Unsupported MP4 video codec: " + codec);
      }
   }

   private static ByteBuffer getMpeg4CodecPrivate(SeekableDemuxerTrack videoTrack) {
      if (videoTrack instanceof AbstractMP4DemuxerTrack mp4Track && mp4Track.getSampleEntries().length != 0) {
         SampleEntry sampleEntry = mp4Track.getSampleEntries()[0];
         LeafBox esds = (LeafBox)NodeBox.findFirst(sampleEntry, LeafBox.class, "esds");
         if (esds == null) {
            esds = (LeafBox)NodeBox.findFirstPath(sampleEntry, LeafBox.class, new String[]{null, "esds"});
         }

         return esds == null ? null : ((EsdsBox)BoxUtil.as(EsdsBox.class, esds)).getStreamInfo();
      }

      return null;
   }

   private static Codec getCodec(DemuxerTrack videoTrack) {
      Codec codec = videoTrack.getMeta().getCodec();
      if (codec == null && videoTrack instanceof AbstractMP4DemuxerTrack mp4Track && mp4Track.getSampleEntries().length != 0) {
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

      return codec;
   }

   private static boolean isSupportedCodec(DemuxerTrack videoTrack) {
      Codec codec = getCodec(videoTrack);
      return codec == Codec.H264 || codec == Codec.MPEG4 || codec == Codec.MPEG2 || codec == Codec.PRORES;
   }

   private static NativeImage toNativeImage(Picture picture) throws IOException {
      BufferedImage buffered = AWTUtil.toBufferedImage(picture);
      NativeImage nativeImage = null;

      NativeImage exception;
      try {
         nativeImage = new NativeImage(buffered.getWidth(), buffered.getHeight(), false);
         copyPixels(buffered, nativeImage);
         exception = nativeImage;
      } catch (RuntimeException | IOException var7) {
         if (nativeImage != null) {
            nativeImage.close();
         }

         throw var7;
      } finally {
         buffered.flush();
      }

      return exception;
   }

   private static NativeImage toNativeImage(ByteBuffer frame, int width, int height) throws IOException {
      int byteCount = Math.multiplyExact(Math.multiplyExact(width, height), 3);
      if (frame.remaining() != byteCount) {
         throw new IOException("Decoded video stream frame has an unexpected size");
      } else {
         byte[] pixels = new byte[byteCount];
         frame.duplicate().get(pixels);
         NativeImage nativeImage = new NativeImage(width, height, false);

         try {
            int y = 0;

            for (int offset = 0; y < height; y++) {
               for (int x = 0; x < width; offset += 3) {
                  int blue = pixels[offset] & 255;
                  int green = pixels[offset + 1] & 255;
                  int red = pixels[offset + 2] & 255;
                  nativeImage.setPixelRGBA(x, y, 0xFF000000 | blue << 16 | green << 8 | red);
                  x++;
               }
            }

            return nativeImage;
         } catch (RuntimeException var12) {
            nativeImage.close();
            throw var12;
         }
      }
   }

   private static void copyPixels(BufferedImage buffered, NativeImage nativeImage) throws IOException {
      if (buffered.getWidth() == nativeImage.getWidth() && buffered.getHeight() == nativeImage.getHeight()) {
         if (!(buffered.getRaster().getDataBuffer() instanceof DataBufferByte dataBuffer)) {
            throw new IOException("Unsupported decoded video frame format");
         } else {
            int var12 = buffered.getWidth();
            int height = buffered.getHeight();
            byte[] pixels = dataBuffer.getData();
            if ((long)pixels.length < (long)var12 * (long)height * 3L) {
               throw new IOException("Decoded video frame is incomplete");
            } else {
               int y = 0;

               for (int offset = 0; y < height; y++) {
                  for (int x = 0; x < var12; offset += 3) {
                     int blue = pixels[offset] & 255;
                     int green = pixels[offset + 1] & 255;
                     int red = pixels[offset + 2] & 255;
                     nativeImage.setPixelRGBA(x, y, 0xFF000000 | blue << 16 | green << 8 | red);
                     x++;
                  }
               }
            }
         }
      } else {
         throw new IOException("Video frame dimensions changed during playback");
      }
   }

   private void copyPixels(BufferedImage buffered, ByteBuffer frame) throws IOException {
      if (buffered.getWidth() == this.metadata.width && buffered.getHeight() == this.metadata.height) {
         if (buffered.getRaster().getDataBuffer() instanceof DataBufferByte dataBuffer) {
            int var6 = Math.multiplyExact(Math.multiplyExact(buffered.getWidth(), buffered.getHeight()), 3);
            byte[] pixels = dataBuffer.getData();
            if (pixels.length >= var6 && frame.capacity() >= var6) {
               frame.clear();
               frame.put(pixels, 0, var6);
               frame.flip();
            } else {
               throw new IOException("Decoded video frame is incomplete");
            }
         } else {
            throw new IOException("Unsupported decoded video frame format");
         }
      } else {
         throw new IOException("Video frame dimensions changed during playback");
      }
   }

   private static void closeDecoder(PictureVideoPlayer.Decoder decoder) {
      if (decoder != null) {
         closeChannel(decoder.channel);
      }
   }

   private static void closeChannel(SeekableByteChannel channel) {
      try {
         channel.close();
      } catch (IOException var2) {
         PictureWallMod.LOGGER.debug("Could not close a video decoder channel", var2);
      }
   }

   PictureVideoPlayer.Metadata metadata() {
      return this.metadata;
   }

   NativeImage takeInitialFrame() {
      NativeImage frame = this.initialFrame;
      this.initialFrame = null;
      return frame;
   }

   void attachTexture(DynamicTexture texture) {
      this.texture = texture;
   }

   DynamicTexture texture() {
      return this.texture;
   }

   long reservedMemoryBytes() {
      return (long)this.metadata.width * (long)this.metadata.height * 17L;
   }

   void prepareFrameBuffers() {
      int allocated = 0;

      try {
         for (int frameBytes = Math.multiplyExact(Math.multiplyExact(this.metadata.width, this.metadata.height), 3); allocated < 3; allocated++) {
            this.reusableFrames.add(ByteBuffer.allocateDirect(frameBytes));
         }
      } catch (RuntimeException var3) {
         this.drainReusableFrames();
         throw var3;
      }
   }

   void start(Runnable onStopped) {
      this.running = true;
      Thread.startVirtualThread(() -> {
         try {
            this.play();
         } catch (RuntimeException | IOException var7) {
            if (this.running) {
               PictureWallMod.LOGGER.warn("Video playback stopped", var7);
            }
         } finally {
            this.running = false;
            closeDecoder(this.decoder);
            FfmpegHardwareDecoder activeHardwareDecoder = this.hardwareDecoder;
            if (activeHardwareDecoder != null) {
               activeHardwareDecoder.close();
            }

            this.drainFrames();
            onStopped.run();
         }
      });
   }

   private void play() throws IOException {
      if (this.streamUrl != null) {
         this.playStream();
      } else {
         try {
            this.playWithHardwareDecoder();
         } catch (IOException var2) {
            if (!this.running) {
               return;
            }

            PictureWallMod.LOGGER.warn("GPU video decoding is unavailable; falling back to JCodec", var2);
            this.playWithSoftwareDecoder();
         }
      }
   }

   private void playStream() throws IOException {
      boolean useHardwareAcceleration = this.hardwareDecoder != null && this.hardwareDecoder.usesHardwareAcceleration();

      while (this.running) {
         try {
            this.playWithHardwareDecoder();
            if (this.running) {
               throw new IOException("FFmpeg video stream stopped unexpectedly");
            }
         } catch (IOException var6) {
            if (!this.running) {
               return;
            }

            boolean streamEnded = var6 instanceof PictureVideoPlayer.VideoStreamEndedException;
            if (streamEnded) {
               PictureWallMod.LOGGER.debug("Video stream ended; reconnecting");
            } else {
               PictureWallMod.LOGGER.warn("Video stream playback failed; reconnecting", var6);
            }

            if (useHardwareAcceleration && !streamEnded) {
               PictureWallMod.LOGGER.warn("Retrying the video stream with FFmpeg software decoding after a GPU decode failure");
               useHardwareAcceleration = false;
            }

            this.waitUntil(System.nanoTime() + TimeUnit.SECONDS.toNanos(2L));
            if (!this.running) {
               return;
            }

            try {
               this.hardwareDecoder = FfmpegHardwareDecoder.openStream(this.streamUrl, this.metadata, useHardwareAcceleration);
            } catch (IOException var5) {
               this.hardwareDecoder = null;
               PictureWallMod.LOGGER.warn("Could not reconnect to the video stream", var5);
            }
         }
      }
   }

   private void playWithHardwareDecoder() throws IOException {
      long playbackStartNanos = System.nanoTime();
      long decodedFrames = 0L;
      FfmpegHardwareDecoder currentDecoder = this.hardwareDecoder;
      if (currentDecoder == null) {
         currentDecoder = FfmpegHardwareDecoder.open(this.data, this.metadata);
      }

      this.hardwareDecoder = currentDecoder;

      try {
         while (this.running) {
            ByteBuffer frame = this.takeReusableFrame();
            if (frame == null) {
               return;
            }

            boolean decoded;
            try {
               decoded = currentDecoder.readFrame(frame);
            } catch (IOException var12) {
               this.releaseFrame(frame);
               throw var12;
            }

            if (!decoded) {
               this.releaseFrame(frame);
               if (this.running) {
                  currentDecoder.verifyExit();
                  if (this.streamUrl == null) {
                     throw new IOException("FFmpeg hardware decoder stopped unexpectedly");
                  }

                  throw new PictureVideoPlayer.VideoStreamEndedException();
               }

               return;
            } else {
               this.waitUntil(playbackStartNanos + decodedFrames * 33333333L);
               if (!this.running) {
                  this.releaseFrame(frame);
                  return;
               }

               this.publishFrame(frame);
               decodedFrames++;
            }
         }
      } finally {
         if (this.hardwareDecoder == currentDecoder) {
            this.hardwareDecoder = null;
         }

         currentDecoder.close();
      }
   }

   private void playWithSoftwareDecoder() throws IOException {
      PictureVideoPlayer.Decoder currentDecoder = this.decoder;
      double loopStartTimestamp = this.initialTimestamp;
      long loopStartNanos = System.nanoTime();
      long lastFrameDeadline = loopStartNanos;
      PictureWithMetadata frame = currentDecoder.grab.getNativeFrameWithMetadata();

      while (this.running) {
         if (frame == null) {
            long loopEnd = loopStartNanos + (long)(this.metadata.duration * 1.0E9);
            this.waitUntil(loopEnd);
            closeDecoder(currentDecoder);
            currentDecoder = openDecoder(this.data);
            this.decoder = currentDecoder;
            frame = currentDecoder.grab.getNativeFrameWithMetadata();
            if (frame == null) {
               throw new IOException("MP4 video contains no decodable frames");
            }

            loopStartTimestamp = frame.getTimestamp();
            loopStartNanos = System.nanoTime();
            lastFrameDeadline = loopStartNanos;
         }

         long deadline = loopStartNanos + Math.max(0L, (long)((frame.getTimestamp() - loopStartTimestamp) * 1.0E9));
         if (deadline - lastFrameDeadline < 33333333L) {
            frame = currentDecoder.grab.getNativeFrameWithMetadata();
         } else {
            this.waitUntil(deadline);
            if (!this.running) {
               break;
            }

            ByteBuffer decoded = this.takeReusableFrame();
            if (decoded == null) {
               break;
            }

            try {
               BufferedImage buffered = AWTUtil.toBufferedImage(frame.getPicture());

               try {
                  this.copyPixels(buffered, decoded);
               } finally {
                  buffered.flush();
               }
            } catch (RuntimeException | IOException var17) {
               this.releaseFrame(decoded);
               throw var17;
            }

            this.publishFrame(decoded);
            lastFrameDeadline = deadline;
            frame = currentDecoder.grab.getNativeFrameWithMetadata();
         }
      }
   }

   private ByteBuffer takeReusableFrame() {
      while (this.running) {
         try {
            ByteBuffer frame = this.reusableFrames.poll(100L, TimeUnit.MILLISECONDS);
            if (frame != null) {
               return frame;
            }
         } catch (InterruptedException var2) {
            Thread.currentThread().interrupt();
            this.running = false;
         }
      }

      return null;
   }

   private void waitUntil(long deadline) {
      while (this.running) {
         long remaining = deadline - System.nanoTime();
         if (remaining <= 0L) {
            return;
         }

         try {
            Thread.sleep(Math.max(1L, Math.min(50L, remaining / 1000000L)));
         } catch (InterruptedException var6) {
            Thread.currentThread().interrupt();
            this.running = false;
         }
      }
   }

   private synchronized void publishFrame(ByteBuffer image) {
      if (this.running) {
         if (!this.frames.offer(image)) {
            ByteBuffer discarded = this.frames.poll();
            if (discarded != null) {
               this.recycleFrame(discarded);
            }

            if (!this.frames.offer(image)) {
               this.recycleFrame(image);
            }
         }
      }
   }

   synchronized ByteBuffer pollLatestFrame() {
      ByteBuffer latest = this.frames.poll();
      if (latest == null) {
         return null;
      } else {
         ByteBuffer next;
         while ((next = this.frames.poll()) != null) {
            this.recycleFrame(latest);
            latest = next;
         }

         return latest;
      }
   }

   synchronized void releaseFrame(ByteBuffer frame) {
      this.recycleFrame(frame);
   }

   private void recycleFrame(ByteBuffer frame) {
      if (this.running) {
         this.reusableFrames.offer(frame);
      }
   }

   void close() {
      this.running = false;
      FfmpegHardwareDecoder hardwareDecoder = this.hardwareDecoder;
      if (hardwareDecoder != null) {
         hardwareDecoder.close();
      }

      if (this.initialFrame != null) {
         this.initialFrame.close();
         this.initialFrame = null;
      }

      this.drainFrames();
   }

   private synchronized void drainFrames() {
      this.frames.clear();
      this.drainReusableFrames();
   }

   private void drainReusableFrames() {
      this.reusableFrames.clear();
   }

   private static record Decoder(SeekableByteChannel channel, FrameGrab grab) {
   }

   static record Metadata(int width, int height, double duration) {
   }

   private static final class VideoStreamEndedException extends IOException {
      private VideoStreamEndedException() {
         super("Video stream ended; reconnecting");
      }
   }
}
