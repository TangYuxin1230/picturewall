package com.rong.picturewall;

import com.mojang.blaze3d.platform.NativeImage;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.concurrent.ArrayBlockingQueue;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

final class PictureGifPlayer {
   private static final int MAX_GIF_BYTES = 5242880;
   private static final int MAX_FRAME_COUNT = 300;
   private static final int MAX_DIMENSION = 1280;
   private static final long MAX_PIXELS = 921600L;
   private static final long MIN_FRAME_DELAY_MILLIS = 50L;
   private final PictureGifPlayer.GifDecoder decoder;
   private final PictureGifPlayer.Metadata metadata;
   private final ArrayBlockingQueue<NativeImage> frames = new ArrayBlockingQueue<>(2);
   private volatile boolean running;
   private volatile boolean started;
   private volatile DynamicTexture texture;
   private NativeImage initialFrame;
   private long initialDelayMillis;

   private PictureGifPlayer(PictureGifPlayer.GifDecoder decoder, PictureGifPlayer.Metadata metadata, NativeImage initialFrame, long initialDelayMillis) {
      this.decoder = decoder;
      this.metadata = metadata;
      this.initialFrame = initialFrame;
      this.initialDelayMillis = initialDelayMillis;
   }

   static boolean isGif(byte[] data) {
      return data.length >= 6 && data[0] == 71 && data[1] == 73 && data[2] == 70 && data[3] == 56 && (data[4] == 55 || data[4] == 57) && data[5] == 97;
   }

   static boolean isAnimated(byte[] data) throws IOException {
      boolean var2;
      try (PictureGifPlayer.GifDecoder decoder = PictureGifPlayer.GifDecoder.open(data)) {
         var2 = decoder.metadata.frameCount > 1;
      }

      return var2;
   }

   static void validate(byte[] data) throws IOException {
      try {
         try (PictureGifPlayer.GifDecoder decoder = PictureGifPlayer.GifDecoder.open(data)) {
            if (decoder.metadata.frameCount > 1) {
               validateAnimationDimensions(decoder.metadata.width, decoder.metadata.height);
               if (decoder.metadata.frameCount > 300) {
                  throw new IOException("Animated GIF exceeds the 300-frame limit");
               }
            }

            BufferedImage firstFrame = decoder.reader.read(0);
            if (firstFrame == null) {
               throw new IOException("GIF contains no decodable frames");
            }

            firstFrame.flush();
         }
      } catch (RuntimeException var6) {
         throw new IOException("Could not read the GIF animation", var6);
      }
   }

   static PictureGifPlayer open(byte[] data) throws IOException {
      PictureGifPlayer.GifDecoder decoder = PictureGifPlayer.GifDecoder.open(data);
      NativeImage initialFrame = null;

      try {
         PictureGifPlayer.Metadata metadata = decoder.metadata;
         if (metadata.frameCount >= 2 && metadata.frameCount <= 300) {
            validateAnimationDimensions(metadata.width, metadata.height);
            PictureGifPlayer.Frame first = decoder.readNextFrame();
            initialFrame = first.image;
            return new PictureGifPlayer(decoder, metadata, initialFrame, first.delayMillis);
         } else {
            throw new IOException("Animated GIF must contain 2 to 300 frames");
         }
      } catch (IOException var5) {
         if (initialFrame != null) {
            initialFrame.close();
         }

         decoder.close();
         throw var5;
      } catch (RuntimeException var6) {
         if (initialFrame != null) {
            initialFrame.close();
         }

         decoder.close();
         throw new IOException("Could not decode the first GIF frame", var6);
      }
   }

   private static void validateAnimationDimensions(int width, int height) throws IOException {
      if (width < 1 || height < 1 || width > 1280 || height > 1280 || (long)width * (long)height > 921600L) {
         throw new IOException("Animated GIF dimensions exceed the supported 1280-pixel side or pixel limits");
      }
   }

   PictureGifPlayer.Metadata metadata() {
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

   void start(Runnable onStopped) {
      this.running = true;
      this.started = true;

      try {
         Thread.startVirtualThread(() -> {
            try {
               this.play();
            } catch (RuntimeException | IOException var6) {
               if (this.running) {
                  PictureWallMod.LOGGER.warn("Animated GIF playback stopped", var6);
               }
            } finally {
               this.running = false;
               this.decoder.close();
               this.drainFrames();
               onStopped.run();
            }
         });
      } catch (RuntimeException var3) {
         this.running = false;
         this.started = false;
         this.decoder.close();
         throw var3;
      }
   }

   private void play() throws IOException {
      PictureGifPlayer.Frame frame = this.decoder.readNextFrame();
      long deadline = System.nanoTime() + this.initialDelayMillis * 1000000L;

      try {
         while (this.running) {
            this.waitUntil(deadline);
            if (!this.running) {
               break;
            }

            this.publishFrame(frame.image);
            deadline += frame.delayMillis * 1000000L;
            frame = null;
            frame = this.decoder.readNextFrame();
         }
      } finally {
         if (frame != null) {
            frame.image.close();
         }
      }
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

   private void publishFrame(NativeImage image) {
      if (!this.frames.offer(image)) {
         NativeImage discarded = this.frames.poll();
         if (discarded != null) {
            discarded.close();
         }

         if (!this.frames.offer(image)) {
            image.close();
         }
      }
   }

   NativeImage pollLatestFrame() {
      NativeImage latest = this.frames.poll();
      if (latest == null) {
         return null;
      } else {
         NativeImage next;
         while ((next = this.frames.poll()) != null) {
            latest.close();
            latest = next;
         }

         return latest;
      }
   }

   void close() {
      this.running = false;
      if (!this.started) {
         this.decoder.close();
      }

      if (this.initialFrame != null) {
         this.initialFrame.close();
         this.initialFrame = null;
      }

      this.drainFrames();
   }

   private void drainFrames() {
      NativeImage frame;
      while ((frame = this.frames.poll()) != null) {
         frame.close();
      }
   }

   private static NativeImage toNativeImage(BufferedImage image) throws IOException {
      ByteArrayOutputStream encoded = new ByteArrayOutputStream();
      if (!ImageIO.write(image, "png", encoded)) {
         throw new IOException("Could not convert a GIF frame");
      } else {
         return NativeImage.read(new ByteArrayInputStream(encoded.toByteArray()));
      }
   }

   private static record Frame(NativeImage image, long delayMillis) {
   }

   private static record FrameInfo(int x, int y, int width, int height, String disposal, long delayMillis) {
   }

   private static final class GifDecoder implements AutoCloseable {
      private final ImageInputStream input;
      private final ImageReader reader;
      private final PictureGifPlayer.Metadata metadata;
      private BufferedImage canvas;
      private PictureGifPlayer.GifDecoder.PreviousFrame previousFrame;
      private int frameIndex;

      private GifDecoder(ImageInputStream input, ImageReader reader, PictureGifPlayer.Metadata metadata) {
         this.input = input;
         this.reader = reader;
         this.metadata = metadata;
      }

      private static PictureGifPlayer.GifDecoder open(byte[] data) throws IOException {
         if (PictureGifPlayer.isGif(data) && data.length <= 5242880) {
            ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(data));
            if (input == null) {
               throw new IOException("Could not open the GIF image data");
            } else {
               ImageReader reader = null;

               try {
                  Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
                  if (!readers.hasNext()) {
                     throw new IOException("Unsupported GIF image data");
                  } else {
                     reader = readers.next();
                     if (!"gif".equalsIgnoreCase(reader.getFormatName())) {
                        throw new IOException("Unsupported GIF image data");
                     } else {
                        reader.setInput(input, false, false);
                        int frameCount = reader.getNumImages(true);
                        if (frameCount < 1) {
                           throw new IOException("GIF contains no frames");
                        } else {
                           int width = reader.getWidth(0);
                           int height = reader.getHeight(0);
                           IIOMetadata streamMetadata = reader.getStreamMetadata();
                           if (streamMetadata != null) {
                              Node screen = child(streamMetadata.getAsTree("javax_imageio_gif_stream_1.0"), "LogicalScreenDescriptor");
                              if (screen != null) {
                                 width = intAttribute(screen, "logicalScreenWidth", width);
                                 height = intAttribute(screen, "logicalScreenHeight", height);
                              }
                           }

                           return new PictureGifPlayer.GifDecoder(input, reader, new PictureGifPlayer.Metadata(width, height, frameCount));
                        }
                     }
                  }
               } catch (RuntimeException | IOException var10) {
                  if (reader != null) {
                     reader.dispose();
                  }

                  try {
                     input.close();
                  } catch (IOException var9) {
                     PictureWallMod.LOGGER.debug("Could not close a GIF image stream", var9);
                  }

                  if (var10 instanceof IOException ioException) {
                     throw ioException;
                  } else {
                     throw new IOException("Could not read GIF metadata", var10);
                  }
               }
            }
         } else {
            throw new IOException("Invalid or oversized GIF");
         }
      }

      private PictureGifPlayer.Frame readNextFrame() throws IOException {
         if (this.canvas == null) {
            this.canvas = new BufferedImage(this.metadata.width, this.metadata.height, 2);
         }

         if (this.frameIndex >= this.metadata.frameCount) {
            if (this.previousFrame != null && this.previousFrame.restoreCanvas != null) {
               this.previousFrame.restoreCanvas.flush();
            }

            this.canvas.flush();
            this.canvas = new BufferedImage(this.metadata.width, this.metadata.height, 2);
            this.previousFrame = null;
            this.frameIndex = 0;
         } else {
            this.applyPreviousDisposal();
         }

         PictureGifPlayer.FrameInfo info = this.readFrameInfo(this.frameIndex);
         BufferedImage restoreCanvas = "restoreToPrevious".equals(info.disposal) ? copy(this.canvas) : null;
         BufferedImage frame = this.reader.read(this.frameIndex);
         if (frame == null) {
            throw new IOException("GIF frame " + this.frameIndex + " could not be decoded");
         } else {
            Graphics2D graphics = this.canvas.createGraphics();

            try {
               graphics.setComposite(AlphaComposite.SrcOver);
               graphics.drawImage(frame, info.x, info.y, null);
            } finally {
               graphics.dispose();
               frame.flush();
            }

            this.previousFrame = new PictureGifPlayer.GifDecoder.PreviousFrame(info, restoreCanvas);
            this.frameIndex++;
            return new PictureGifPlayer.Frame(PictureGifPlayer.toNativeImage(this.canvas), info.delayMillis);
         }
      }

      private PictureGifPlayer.FrameInfo readFrameInfo(int index) throws IOException {
         IIOMetadata imageMetadata = this.reader.getImageMetadata(index);
         Node root = imageMetadata.getAsTree("javax_imageio_gif_image_1.0");
         Node descriptor = child(root, "ImageDescriptor");
         Node control = child(root, "GraphicControlExtension");
         int x = descriptor == null ? 0 : intAttribute(descriptor, "imageLeftPosition", 0);
         int y = descriptor == null ? 0 : intAttribute(descriptor, "imageTopPosition", 0);
         int width = descriptor == null ? this.reader.getWidth(index) : intAttribute(descriptor, "imageWidth", this.reader.getWidth(index));
         int height = descriptor == null ? this.reader.getHeight(index) : intAttribute(descriptor, "imageHeight", this.reader.getHeight(index));
         String disposal = control == null ? "none" : stringAttribute(control, "disposalMethod", "none");
         long delay = control == null ? 100L : (long)intAttribute(control, "delayTime", 10) * 10L;
         if (width >= 1 && height >= 1 && x >= 0 && y >= 0 && x + width <= this.metadata.width && y + height <= this.metadata.height) {
            return new PictureGifPlayer.FrameInfo(x, y, width, height, disposal, Math.max(50L, delay));
         } else {
            throw new IOException("GIF frame dimensions are invalid");
         }
      }

      private void applyPreviousDisposal() {
         if (this.previousFrame != null) {
            PictureGifPlayer.FrameInfo info = this.previousFrame.info;
            String var2 = info.disposal;
            switch (var2) {
               case "restoreToBackgroundColor":
                  Graphics2D graphics = this.canvas.createGraphics();

                  try {
                     graphics.setComposite(AlphaComposite.Clear);
                     graphics.fillRect(info.x, info.y, info.width, info.height);
                     break;
                  } finally {
                     graphics.dispose();
                  }
               case "restoreToPrevious":
                  if (this.previousFrame.restoreCanvas != null) {
                     this.canvas.flush();
                     this.canvas = this.previousFrame.restoreCanvas;
                  }
            }

            this.previousFrame = null;
         }
      }

      private static BufferedImage copy(BufferedImage source) {
         BufferedImage result = new BufferedImage(source.getWidth(), source.getHeight(), 2);
         Graphics2D graphics = result.createGraphics();

         try {
            graphics.drawImage(source, 0, 0, null);
         } finally {
            graphics.dispose();
         }

         return result;
      }

      private static Node child(Node parent, String name) {
         for (Node node = parent == null ? null : parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (name.equals(node.getNodeName())) {
               return node;
            }
         }

         return null;
      }

      private static int intAttribute(Node node, String name, int fallback) {
         String value = stringAttribute(node, name, null);
         if (value == null) {
            return fallback;
         } else {
            try {
               return Integer.parseInt(value);
            } catch (NumberFormatException var5) {
               return fallback;
            }
         }
      }

      private static String stringAttribute(Node node, String name, String fallback) {
         NamedNodeMap attributes = node.getAttributes();
         Node attribute = attributes == null ? null : attributes.getNamedItem(name);
         return attribute == null ? fallback : attribute.getNodeValue();
      }

      @Override
      public void close() {
         this.reader.dispose();
         if (this.canvas != null) {
            this.canvas.flush();
         }

         if (this.previousFrame != null && this.previousFrame.restoreCanvas != null) {
            this.previousFrame.restoreCanvas.flush();
         }

         try {
            this.input.close();
         } catch (IOException var2) {
            PictureWallMod.LOGGER.debug("Could not close a GIF image stream", var2);
         }
      }

      private static record PreviousFrame(PictureGifPlayer.FrameInfo info, BufferedImage restoreCanvas) {
      }
   }

   static record Metadata(int width, int height, int frameCount) {
   }
}
