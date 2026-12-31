package com.rong.picturewall;

import net.minecraftforge.network.PacketDistributor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

public class ImageSourceScreen extends Screen {
   private final BlockPos pos;
   private ImageCrop crop;
   private EditBox sourceField;
   private EditBox pathField;
   private Button cropButton;
   private String pendingSource;
   private String pendingPath = "";
   private String status = "";

   public ImageSourceScreen(BlockPos pos, String source, ImageCrop crop) {
      super(Component.translatable("picturewall.editor.title"));
      this.pos = pos;
      this.pendingSource = source;
      this.crop = crop;
   }

   protected void init() {
      int centerX = this.width / 2;
      this.sourceField = new EditBox(this.font, centerX - 150, this.height / 2 - 48, 300, 20, Component.empty());
      this.sourceField.setMaxLength(2048);
      this.sourceField.setHint(Component.translatable("picturewall.editor.placeholder"));
      this.sourceField.setValue(this.pendingSource);
      this.addRenderableWidget(this.sourceField);
      this.pathField = new EditBox(this.font, centerX - 150, this.height / 2 - 18, 300, 20, Component.empty());
      this.pathField.setMaxLength(4096);
      this.pathField.setHint(Component.translatable("picturewall.editor.path_placeholder"));
      this.pathField.setValue(this.pendingPath);
      this.addRenderableWidget(this.pathField);
      this.addRenderableWidget(
         Button.builder(Component.translatable("picturewall.editor.import"), button -> this.importImage())
            .bounds(centerX - 150, this.height / 2 + 10, 96, 20)
            .build()
      );
      this.addRenderableWidget(
         Button.builder(Component.translatable("picturewall.editor.browse"), button -> this.browseImages())
            .bounds(centerX - 48, this.height / 2 + 10, 96, 20)
            .build()
      );
      this.addRenderableWidget(
         Button.builder(Component.translatable("picturewall.editor.save"), button -> this.save()).bounds(centerX + 54, this.height / 2 + 10, 96, 20).build()
      );
      this.cropButton = Button.builder(Component.translatable("picturewall.editor.crop"), button -> this.openCropEditor())
         .bounds(centerX - 60, this.height / 2 + 36, 120, 20)
         .build();
      this.cropButton.active = !this.sourceField.getValue().isBlank();
      this.addRenderableWidget(this.cropButton);
      this.addRenderableWidget(
         Button.builder(Component.translatable("gui.cancel"), button -> this.onClose()).bounds(centerX - 75, this.height / 2 + 62, 150, 20).build()
      );
   }

   private void importImage() {
      String enteredPath = this.pathField.getValue().trim();
      if (enteredPath.length() >= 2 && enteredPath.startsWith("\"") && enteredPath.endsWith("\"")) {
         enteredPath = enteredPath.substring(1, enteredPath.length() - 1);
      }

      if (enteredPath.isBlank()) {
         this.status = Component.translatable("picturewall.editor.path_required").getString();
      } else {
         try {
            this.importImage(Path.of(enteredPath));
         } catch (InvalidPathException var3) {
            this.status = Component.translatable("picturewall.editor.invalid_path").getString();
         }
      }
   }

   void importImage(Path selectedPath) {
      try {
         if (!Files.isRegularFile(selectedPath) || Files.size(selectedPath) > 52428800L) {
            this.status = Component.translatable("picturewall.editor.invalid_image").getString();
            return;
         }

         byte[] imageBytes = Files.readAllBytes(selectedPath);
         PictureTextureCache.MediaType mediaType = PictureTextureCache.validateMedia(imageBytes);
         String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(imageBytes));

         String extension = switch (mediaType) {
            case GIF -> ".gif";
            case VIDEO -> ".mp4";
            case IMAGE -> "";
         };
         String filename = hash + extension;
         Path directory = Minecraft.getInstance().gameDirectory.toPath().resolve("config/picturewall");
         Files.createDirectories(directory);
         Path importedImage = directory.resolve(filename);
         if (!Files.exists(importedImage)) {
            Files.write(importedImage, imageBytes);
         }

         this.pendingSource = "local:" + filename;
         this.sourceField.setValue("local:" + filename);
         this.cropButton.active = true;
         this.pendingPath = "";
         this.pathField.setValue("");
         this.status = Component.translatable("picturewall.editor.imported").getString();
      } catch (NoSuchAlgorithmException | RuntimeException | IOException var9) {
         PictureWallMod.LOGGER.error("Could not import image from the provided path", var9);
         this.status = Component.translatable("picturewall.editor.import_failed").getString();
      }
   }

   private void browseImages() {
      this.pendingSource = this.sourceField.getValue();
      this.pendingPath = this.pathField.getValue();

      try {
         String enteredPath = this.pendingPath.trim();
         if (enteredPath.length() >= 2 && enteredPath.startsWith("\"") && enteredPath.endsWith("\"")) {
            enteredPath = enteredPath.substring(1, enteredPath.length() - 1);
         }

         Path candidate = enteredPath.isBlank() ? Path.of(System.getProperty("user.home")) : Path.of(enteredPath);
         Path startDirectory = Files.isDirectory(candidate) ? candidate : candidate.getParent();
         if (startDirectory == null || !Files.isDirectory(startDirectory)) {
            startDirectory = Path.of(System.getProperty("user.home"));
         }

         Minecraft.getInstance().setScreen(new LocalImagePickerScreen(this, startDirectory));
      } catch (SecurityException | InvalidPathException var4) {
         this.status = Component.translatable("picturewall.editor.invalid_path").getString();
      }
   }

   private void openCropEditor() {
      String source = this.sourceField.getValue().trim();
      if (source.isEmpty()) {
         this.status = Component.translatable("picturewall.editor.crop_requires_image").getString();
      } else {
         this.pendingSource = source;
         this.pendingPath = this.pathField.getValue();
         Minecraft.getInstance().setScreen(new ImageCropScreen(this, this.crop, source));
      }
   }

   void setCrop(ImageCrop crop) {
      this.crop = crop;
   }

   BlockPos getPos() {
      return this.pos;
   }

   private void save() {
      String source = this.sourceField.getValue().trim();
      if (!source.isEmpty() && !PictureFrameBlockEntity.isValidSource(source)) {
         this.status = Component.translatable("picturewall.editor.invalid_source").getString();
      } else {
         if (!source.isEmpty()) {
            PictureTextureCache.retry(source);
         }

         this.pendingSource = source;
         if (source.isEmpty()) {
            this.crop = ImageCrop.NONE;
         }

         PictureWallMod.CHANNEL.send(new SetImagePayload(this.pos, source, this.crop), PacketDistributor.SERVER.noArg());
         this.onClose();
      }
   }

   public void render(GuiGraphics context, int mouseX, int mouseY, float delta) {
      this.renderBackground(context, mouseX, mouseY, delta);
      context.drawCenteredString(this.font, this.title, this.width / 2, this.height / 2 - 78, 16777215);
      super.render(context, mouseX, mouseY, delta);
      if (!this.status.isEmpty()) {
         context.drawCenteredString(this.font, this.status, this.width / 2, this.height / 2 + 88, 16742263);
      }
   }
}
