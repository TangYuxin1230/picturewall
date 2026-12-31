package com.rong.picturewall;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

public final class PictureTextureCache {
   private static final long MAX_IMAGE_BYTES = 5242880L;
   private static final long MAX_TEXTURE_MEMORY_BYTES = 134217728L;
   private static final int MAX_TEXTURES = 64;
   private static final int MAX_ACTIVE_VIDEOS = 2;
   private static final int MAX_ACTIVE_GIFS = 2;
   private static final Set<String> SUPPORTED_IMAGE_FORMATS = Set.of("png", "jpeg", "jpg", "gif", "bmp", "wbmp", "tiff", "tif");
   private static final Map<String, PictureTextureCache.Texture> TEXTURES = new ConcurrentHashMap<>();
   private static final Map<String, PictureVideoPlayer> VIDEOS = new ConcurrentHashMap<>();
   private static final Map<String, PictureGifPlayer> GIFS = new ConcurrentHashMap<>();
   private static final Map<String, Boolean> LOADING = new ConcurrentHashMap<>();
   private static final Set<String> FAILED = ConcurrentHashMap.newKeySet();
   private static final Set<String> APPROVED_REMOTE_SOURCES = ConcurrentHashMap.newKeySet();
   private static final AtomicInteger TEXTURE_COUNT = new AtomicInteger();
   private static final AtomicInteger ACTIVE_VIDEO_COUNT = new AtomicInteger();
   private static final AtomicInteger ACTIVE_GIF_COUNT = new AtomicInteger();
   private static final AtomicLong TEXTURE_MEMORY_BYTES = new AtomicLong();

   private static byte[] convertToPng(byte[] bytes) throws IOException {
      BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
      if (image == null) {
         throw new IOException("Image data could not be decoded");
      } else {
         byte[] var3;
         try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!ImageIO.write(image, "png", output)) {
               throw new IOException("Could not convert image to PNG");
            }

            var3 = output.toByteArray();
         } finally {
            image.flush();
         }

         return var3;
      }
   }

   private PictureTextureCache() {
   }

   public static void retry(String source) {
      FAILED.remove(source);
      if (!source.startsWith("local:")) {
         APPROVED_REMOTE_SOURCES.add(source);
      }
   }

   public static boolean hasFailed(String source) {
      return FAILED.contains(source);
   }

   public static PictureTextureCache.Texture get(String source) {
      PictureTextureCache.Texture cached = TEXTURES.get(source);
      if (cached != null) {
         updateVideoTexture(source);
         updateGifTexture(source);
         return cached;
      } else if (FAILED.contains(source)) {
         return null;
      } else if (!source.startsWith("local:") && !APPROVED_REMOTE_SOURCES.contains(source)) {
         return null;
      } else {
         if (LOADING.putIfAbsent(source, true) == null) {
            if (!reserveTextureSlot()) {
               LOADING.remove(source);
               return null;
            }

            try {
               Thread.startVirtualThread(() -> load(source));
            } catch (RuntimeException var3) {
               LOADING.remove(source);
               TEXTURE_COUNT.decrementAndGet();
               FAILED.add(source);
               PictureWallMod.LOGGER.error("Could not start image loading for a picture frame", var3);
            }
         }

         return null;
      }
   }

   private static void load(String source) {
      try {
         if (isVideoStreamUrl(source)) {
            loadVideo(source, () -> PictureVideoPlayer.openStream(source));
            return;
         }

         byte[] bytes = readBytes(source);
         if (PictureGifPlayer.isGif(bytes) && PictureGifPlayer.isAnimated(bytes)) {
            loadGif(source, bytes);
            return;
         }

         if (PictureVideoPlayer.isMp4(bytes)) {
            byte[] videoBytes = bytes;
            loadVideo(source, () -> PictureVideoPlayer.open(videoBytes));
            return;
         }

         PictureTextureCache.ImageSize size = validateImage(bytes);
         bytes = convertToPng(bytes);
         long memoryBytes = (long)size.width() * (long)size.height() * 4L;
         if (!reserveTextureMemory(memoryBytes)) {
            throw new IllegalArgumentException("The picture texture memory limit has been reached");
         }

         NativeImage image;
         try {
            image = NativeImage.read(new ByteArrayInputStream(bytes));
         } catch (Exception var8) {
            TEXTURE_MEMORY_BYTES.addAndGet(-memoryBytes);
            throw var8;
         }

         try {
            Minecraft.getInstance().execute(() -> {
               try {
                  ResourceLocation id = Minecraft.getInstance().getTextureManager().register("picturewall", new DynamicTexture(image));
                  TEXTURES.put(source, new PictureTextureCache.Texture(id, size.width(), size.height()));
               } catch (RuntimeException var9x) {
                  image.close();
                  TEXTURE_MEMORY_BYTES.addAndGet(-memoryBytes);
                  TEXTURE_COUNT.decrementAndGet();
                  FAILED.add(source);
                  PictureWallMod.LOGGER.error("Could not create texture for {}", source, var9x);
               } finally {
                  LOADING.remove(source);
               }
            });
         } catch (RuntimeException var7) {
            image.close();
            TEXTURE_MEMORY_BYTES.addAndGet(-memoryBytes);
            throw var7;
         }
      } catch (Exception var9) {
         LOADING.remove(source);
         TEXTURE_COUNT.decrementAndGet();
         FAILED.add(source);
         PictureWallMod.LOGGER.warn("Could not load a picture texture", var9);
      }
   }

   private static void loadGif(String source, byte[] bytes) throws IOException {
      if (!reserveGifSlot()) {
         throw new IOException("The client already has the maximum number of animated GIFs");
      } else {
         PictureGifPlayer player = null;
         long memoryBytes = 0L;
         boolean memoryReserved = false;
         boolean handedOff = false;

         try {
            player = PictureGifPlayer.open(bytes);
            PictureGifPlayer.Metadata metadata = player.metadata();
            memoryBytes = (long)metadata.width() * (long)metadata.height() * 4L;
            if (!reserveTextureMemory(memoryBytes)) {
               throw new IOException("The picture texture memory limit has been reached");
            }

            memoryReserved = true;
            PictureGifPlayer gif = player;
            long reservedMemory = memoryBytes;
            Minecraft.getInstance().execute(() -> registerGif(source, gif, reservedMemory));
            handedOff = true;
         } finally {
            if (!handedOff) {
               if (player != null) {
                  player.close();
               }

               if (memoryReserved) {
                  TEXTURE_MEMORY_BYTES.addAndGet(-memoryBytes);
               }

               ACTIVE_GIF_COUNT.decrementAndGet();
            }
         }
      }
   }

   private static void registerGif(String source, PictureGifPlayer player, long memoryBytes) {
      NativeImage initialFrame = player.takeInitialFrame();
      DynamicTexture dynamicTexture = null;
      ResourceLocation id = null;

      try {
         dynamicTexture = new DynamicTexture(initialFrame);
         id = Minecraft.getInstance().getTextureManager().register("picturewall_gif", dynamicTexture);
         player.attachTexture(dynamicTexture);
         TEXTURES.put(source, new PictureTextureCache.Texture(id, player.metadata().width(), player.metadata().height()));
         GIFS.put(source, player);
         player.start(ACTIVE_GIF_COUNT::decrementAndGet);
      } catch (RuntimeException var11) {
         if (id != null) {
            Minecraft.getInstance().getTextureManager().release(id);
         } else if (dynamicTexture != null) {
            dynamicTexture.close();
         } else if (initialFrame != null) {
            initialFrame.close();
         }

         player.close();
         TEXTURES.remove(source);
         GIFS.remove(source);
         TEXTURE_MEMORY_BYTES.addAndGet(-memoryBytes);
         TEXTURE_COUNT.decrementAndGet();
         ACTIVE_GIF_COUNT.decrementAndGet();
         FAILED.add(source);
         PictureWallMod.LOGGER.error("Could not start animated GIF playback for {}", source, var11);
      } finally {
         LOADING.remove(source);
      }
   }

   private static void loadVideo(String source, PictureTextureCache.VideoPlayerFactory playerFactory) throws IOException {
      if (!reserveVideoSlot()) {
         throw new IOException("The client already has the maximum number of active videos");
      } else {
         PictureVideoPlayer player = null;
         long memoryBytes = 0L;
         boolean memoryReserved = false;
         boolean handedOff = false;

         try {
            player = playerFactory.open();
            memoryBytes = player.reservedMemoryBytes();
            if (!reserveTextureMemory(memoryBytes)) {
               throw new IOException("The picture texture memory limit has been reached");
            }

            memoryReserved = true;
            player.prepareFrameBuffers();
            PictureVideoPlayer video = player;
            long reservedMemory = memoryBytes;
            Minecraft.getInstance().execute(() -> registerVideo(source, video, reservedMemory));
            handedOff = true;
         } finally {
            if (!handedOff) {
               if (player != null) {
                  player.close();
               }

               if (memoryReserved) {
                  TEXTURE_MEMORY_BYTES.addAndGet(-memoryBytes);
               }

               ACTIVE_VIDEO_COUNT.decrementAndGet();
            }
         }
      }
   }

   private static boolean isVideoStreamUrl(String source) {
      try {
         URI uri = URI.create(source);
         if (uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
            String path = uri.getPath();
            if (path == null) {
               return false;
            } else {
               String normalizedPath = path.toLowerCase(Locale.ROOT);
               return normalizedPath.endsWith(".m3u8") || normalizedPath.endsWith(".m3u") || normalizedPath.endsWith(".mpd");
            }
         } else {
            return false;
         }
      } catch (IllegalArgumentException var4) {
         return false;
      }
   }

   private static void registerVideo(String source, PictureVideoPlayer player, long memoryBytes) {
      NativeImage initialFrame = player.takeInitialFrame();
      DynamicTexture dynamicTexture = null;
      ResourceLocation id = null;

      try {
         dynamicTexture = new DynamicTexture(initialFrame);
         id = Minecraft.getInstance().getTextureManager().register("picturewall_video", dynamicTexture);
         player.attachTexture(dynamicTexture);
         TEXTURES.put(source, new PictureTextureCache.Texture(id, player.metadata().width(), player.metadata().height()));
         VIDEOS.put(source, player);
         player.start(ACTIVE_VIDEO_COUNT::decrementAndGet);
      } catch (RuntimeException var11) {
         if (id != null) {
            Minecraft.getInstance().getTextureManager().release(id);
         } else if (dynamicTexture != null) {
            dynamicTexture.close();
         } else if (initialFrame != null) {
            initialFrame.close();
         }

         player.close();
         TEXTURES.remove(source);
         VIDEOS.remove(source);
         TEXTURE_MEMORY_BYTES.addAndGet(-memoryBytes);
         TEXTURE_COUNT.decrementAndGet();
         ACTIVE_VIDEO_COUNT.decrementAndGet();
         FAILED.add(source);
         PictureWallMod.LOGGER.error("Could not start video playback for {}", source, var11);
      } finally {
         LOADING.remove(source);
      }
   }

   private static boolean reserveVideoSlot() {
      for (int current = ACTIVE_VIDEO_COUNT.get(); current < 2; current = ACTIVE_VIDEO_COUNT.get()) {
         if (ACTIVE_VIDEO_COUNT.compareAndSet(current, current + 1)) {
            return true;
         }
      }

      return false;
   }

   private static boolean reserveGifSlot() {
      for (int current = ACTIVE_GIF_COUNT.get(); current < 2; current = ACTIVE_GIF_COUNT.get()) {
         if (ACTIVE_GIF_COUNT.compareAndSet(current, current + 1)) {
            return true;
         }
      }

      return false;
   }

   private static void updateVideoTexture(String source) {
      PictureVideoPlayer player = VIDEOS.get(source);
      if (player != null) {
         ByteBuffer frame = player.pollLatestFrame();
         if (frame != null) {
            try {
               DynamicTexture texture = player.texture();
               if (texture != null) {
                  RenderSystem.assertOnRenderThread();
                  int unpackAlignment = GL11.glGetInteger(3317);
                  int unpackRowLength = GL11.glGetInteger(3314);
                  int unpackSkipPixels = GL11.glGetInteger(3316);
                  int unpackSkipRows = GL11.glGetInteger(3315);
                  int unpackBuffer = GL11.glGetInteger(35055);
                  texture.bind();

                  try {
                     GL15.glBindBuffer(35052, 0);
                     GL11.glPixelStorei(3317, 1);
                     GL11.glPixelStorei(3314, 0);
                     GL11.glPixelStorei(3316, 0);
                     GL11.glPixelStorei(3315, 0);
                     GL11.glTexSubImage2D(3553, 0, 0, 0, player.metadata().width(), player.metadata().height(), 32992, 5121, frame);
                  } finally {
                     GL11.glPixelStorei(3317, unpackAlignment);
                     GL11.glPixelStorei(3314, unpackRowLength);
                     GL11.glPixelStorei(3316, unpackSkipPixels);
                     GL11.glPixelStorei(3315, unpackSkipRows);
                     GL15.glBindBuffer(35052, unpackBuffer);
                  }
               }
            } catch (RuntimeException var18) {
               PictureWallMod.LOGGER.warn("Could not update an MP4 video texture", var18);
            } finally {
               player.releaseFrame(frame);
            }
         }
      }
   }

   private static void updateGifTexture(String source) {
      PictureGifPlayer player = GIFS.get(source);
      if (player != null) {
         NativeImage frame = player.pollLatestFrame();
         if (frame != null) {
            try {
               DynamicTexture texture = player.texture();
               if (texture != null) {
                  texture.getPixels().copyFrom(frame);
                  texture.upload();
               }
            } catch (RuntimeException var7) {
               PictureWallMod.LOGGER.warn("Could not update an animated GIF texture", var7);
            } finally {
               frame.close();
            }
         }
      }
   }

   public static void stopAnimations() {
      for (PictureVideoPlayer player : VIDEOS.values()) {
         player.close();
      }

      for (PictureGifPlayer player : GIFS.values()) {
         player.close();
      }

      VIDEOS.clear();
      GIFS.clear();
   }

   public static PictureTextureCache.ImageSize validateImage(byte[] bytes) throws IOException {
      if ((long)bytes.length > 5242880L) {
         throw new IOException("Image file exceeds the 5 MiB limit");
      } else {
         PictureTextureCache.ImageSize var7;
         try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
               throw new IOException("Image data could not be read");
            }

            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
               throw new IOException("Unsupported image format");
            }

            ImageReader reader = readers.next();

            try {
               reader.setInput(input, true, true);
               String format = reader.getFormatName();
               if (!SUPPORTED_IMAGE_FORMATS.contains(format.toLowerCase(Locale.ROOT))) {
                  throw new IOException("Unsupported image format");
               }

               int width = reader.getWidth(0);
               int height = reader.getHeight(0);
               if (width < 1 || height < 1 || width > 4096 || height > 4096 || (long)width * (long)height > 16777216L) {
                  throw new IOException("Image dimensions exceed the supported limit");
               }

               var7 = new PictureTextureCache.ImageSize(width, height);
            } finally {
               reader.dispose();
            }
         }

         return var7;
      }
   }

   public static PictureTextureCache.MediaType validateMedia(byte[] bytes) throws IOException {
      if (PictureGifPlayer.isGif(bytes)) {
         validateImage(bytes);
         if (PictureGifPlayer.isAnimated(bytes)) {
            PictureGifPlayer.validate(bytes);
         }

         return PictureTextureCache.MediaType.GIF;
      } else if (PictureVideoPlayer.isMp4(bytes)) {
         PictureVideoPlayer.validate(bytes);
         return PictureTextureCache.MediaType.VIDEO;
      } else {
         validateImage(bytes);
         return PictureTextureCache.MediaType.IMAGE;
      }
   }

   private static boolean reserveTextureMemory(long bytes) {
      for (long current = TEXTURE_MEMORY_BYTES.get(); current + bytes <= 134217728L; current = TEXTURE_MEMORY_BYTES.get()) {
         if (TEXTURE_MEMORY_BYTES.compareAndSet(current, current + bytes)) {
            return true;
         }
      }

      return false;
   }

   private static boolean reserveTextureSlot() {
      for (int current = TEXTURE_COUNT.get(); current < 64; current = TEXTURE_COUNT.get()) {
         if (TEXTURE_COUNT.compareAndSet(current, current + 1)) {
            return true;
         }
      }

      return false;
   }

   private static byte[] readBytes(String source) throws Exception {
      if (source.startsWith("local:")) {
         String filename = source.substring("local:".length());
         Path directory = Minecraft.getInstance().gameDirectory.toPath().resolve("config/picturewall").toAbsolutePath().normalize();
         Path image = directory.resolve(filename).normalize();
         if (image.getParent().equals(directory) && Files.isRegularFile(image)) {
            if (Files.size(image) > 52428800L) {
               throw new IllegalArgumentException("Media file exceeds the 50 MiB limit");
            } else {
               return Files.readAllBytes(image);
            }
         } else {
            throw new IllegalArgumentException("Local image was not found");
         }
      } else {
         URI uri = URI.create(source);
         if (!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("Only HTTP and HTTPS image URLs are supported");
         } else {
            HttpURLConnection connection = (HttpURLConnection)uri.toURL().openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "image/*,video/mp4");

            byte[] var8;
            try {
               int status = connection.getResponseCode();
               if (status < 200 || status >= 300) {
                  throw new IllegalArgumentException("Image server returned HTTP " + status);
               }

               if (connection.getContentLengthLong() > 52428800L) {
                  throw new IllegalArgumentException("Media response exceeds the 50 MiB limit");
               }

               try (
                  InputStream input = connection.getInputStream();
                  ByteArrayOutputStream output = new ByteArrayOutputStream();
               ) {
                  byte[] buffer = new byte[8192];

                  int count;
                  while ((count = input.read(buffer)) != -1) {
                     if (output.size() + count > 52428800) {
                        throw new IllegalArgumentException("Media response exceeds the 50 MiB limit");
                     }

                     output.write(buffer, 0, count);
                  }

                  var8 = output.toByteArray();
               }
            } finally {
               connection.disconnect();
            }

            return var8;
         }
      }
   }

   public static record ImageSize(int width, int height) {
   }

   public static enum MediaType {
      IMAGE,
      GIF,
      VIDEO;
   }

   public static record Texture(ResourceLocation id, int width, int height) {
   }

   @FunctionalInterface
   private interface VideoPlayerFactory {
      PictureVideoPlayer open() throws IOException;
   }
}
