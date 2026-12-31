package com.rong.picturewall.spigot;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;
import org.bukkit.map.MapPalette;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

final class ImageMedia {
   private static final int MAP_SIZE = 128;
   private final List<BufferedImage> frames;
   private final List<Integer> delays;

   private ImageMedia(List<BufferedImage> frames, List<Integer> delays) {
      this.frames = frames;
      this.delays = delays;
   }

   static ImageMedia load(String source, int maxBytes, int maxFrames, List<String> allowedSchemes) throws IOException {
      URI uri;
      try {
         uri = URI.create(source);
      } catch (IllegalArgumentException exception) {
         throw new IOException("Invalid image URL", exception);
      }
      if (uri.getScheme() == null || !allowedSchemes.contains(uri.getScheme().toLowerCase()) || uri.getHost() == null) {
         throw new IOException("Only http/https image URLs are allowed");
      }

      HttpClient client = HttpClient.newBuilder()
         .followRedirects(HttpClient.Redirect.NORMAL)
         .connectTimeout(Duration.ofSeconds(15))
         .build();
      HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(45)).GET().build();
      HttpResponse<byte[]> response;
      try {
         response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
      } catch (InterruptedException exception) {
         Thread.currentThread().interrupt();
         throw new IOException("Image download interrupted", exception);
      }
      if (response.statusCode() < 200 || response.statusCode() >= 300) {
         throw new IOException("Image server returned HTTP " + response.statusCode());
      }
      byte[] bytes = response.body();
      if (bytes.length == 0 || bytes.length > maxBytes) {
         throw new IOException("Image is empty or larger than " + maxBytes + " bytes");
      }

      if (bytes.length >= 6 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == '8') {
         return loadGif(bytes, maxFrames);
      }
      BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
      if (image == null) {
         throw new IOException("Unsupported image format");
      }
      validateSize(image);
      return new ImageMedia(List.of(image), List.of(100));
   }

   private static ImageMedia loadGif(byte[] bytes, int maxFrames) throws IOException {
      ImageReader reader = ImageIO.getImageReadersByFormatName("gif").next();
      List<BufferedImage> frames = new ArrayList<>();
      List<Integer> delays = new ArrayList<>();
      try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
         reader.setInput(input, false);
         int count = reader.getNumImages(true);
         if (count <= 0) {
            count = 1;
         }
         int limit = Math.min(count, Math.max(1, maxFrames));
         for (int index = 0; index < limit; index++) {
            BufferedImage frame = reader.read(index);
            validateSize(frame);
            frames.add(frame);
            delays.add(readDelay(reader, index));
         }
      } finally {
         reader.dispose();
      }
      return new ImageMedia(frames, delays);
   }

   private static int readDelay(ImageReader reader, int index) {
      try {
         IIOMetadata metadata = reader.getImageMetadata(index);
         Node root = metadata.getAsTree("javax_imageio_gif_image_1.0");
         Node child = root.getFirstChild();
         while (child != null) {
            if ("GraphicControlExtension".equals(child.getNodeName())) {
               NamedNodeMap attributes = child.getAttributes();
               Node delay = attributes.getNamedItem("delayTime");
               if (delay != null) {
                  int centis = Integer.parseInt(delay.getNodeValue());
                  if (centis > 0) {
                     return Math.max(20, centis * 10);
                  }
               }
            }
            child = child.getNextSibling();
         }
      } catch (Exception ignored) {
      }
      return 100;
   }

   private static void validateSize(BufferedImage image) throws IOException {
      if (image.getWidth() <= 0 || image.getHeight() <= 0 || image.getWidth() > 4096 || image.getHeight() > 4096) {
         throw new IOException("Image dimensions must be between 1 and 4096 pixels");
      }
   }

   List<byte[][]> toTiles(int columns, int rows, int maxTotalMaps) throws IOException {
      int tileCount = columns * rows;
      int targetWidth = columns * MAP_SIZE;
      int targetHeight = rows * MAP_SIZE;
      int allowedFrames = Math.max(1, maxTotalMaps / Math.max(1, tileCount));
      int frameCount = Math.min(this.frames.size(), allowedFrames);
      List<byte[][]> result = new ArrayList<>(frameCount);
      for (int frameIndex = 0; frameIndex < frameCount; frameIndex++) {
         BufferedImage scaled = scaleCover(this.frames.get(frameIndex), targetWidth, targetHeight);
         byte[][] tiles = new byte[tileCount][];
         for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
               BufferedImage tile = scaled.getSubimage(column * MAP_SIZE, row * MAP_SIZE, MAP_SIZE, MAP_SIZE);
               byte[] colors = MapPalette.imageToBytes(tile);
               if (colors.length != MAP_SIZE * MAP_SIZE) {
                  throw new IOException("Unexpected map tile size");
               }
               tiles[row * columns + column] = colors;
            }
         }
         result.add(tiles);
      }
      if (result.isEmpty()) {
         throw new IOException("Image has no frames");
      }
      return result;
   }

   List<Integer> delays() {
      return this.delays;
   }

   private static BufferedImage scaleCover(BufferedImage source, int targetWidth, int targetHeight) {
      double scale = Math.max((double)targetWidth / source.getWidth(), (double)targetHeight / source.getHeight());
      int drawWidth = (int)Math.ceil(source.getWidth() * scale);
      int drawHeight = (int)Math.ceil(source.getHeight() * scale);
      BufferedImage output = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
      Graphics2D graphics = output.createGraphics();
      graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
      graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
      graphics.drawImage(source, (targetWidth - drawWidth) / 2, (targetHeight - drawHeight) / 2, drawWidth, drawHeight, null);
      graphics.dispose();
      return output;
   }
}