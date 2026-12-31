package com.rong.picturewall;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class LocalImagePickerScreen extends Screen {
   private static final int MAX_ENTRIES = 5000;
   private static final int CARD_MARGIN = 20;
   private static final int HEADER_HEIGHT = 32;
   private static final int FOOTER_HEIGHT = 36;
   private static final int ROW_GAP = 2;
   private static final int MIN_ROW_HEIGHT = 18;
   private static final int MAX_PAGE_SIZE = 10;
   private final ImageSourceScreen editor;
   private final Path directory;
   private final int page;
   private EditBox directoryField;
   private List<Path> entries = List.of();
   private String status = "";

   public LocalImagePickerScreen(ImageSourceScreen editor, Path directory) {
      this(editor, directory, 0);
   }

   private LocalImagePickerScreen(ImageSourceScreen editor, Path directory, int page) {
      super(Component.translatable("picturewall.picker.title"));
      this.editor = editor;
      this.directory = directory.toAbsolutePath().normalize();
      this.page = page;
   }

   protected void init() {
      LocalImagePickerScreen.PickerLayout layout = this.layout();
      this.directoryField = new EditBox(this.font, layout.pathX, layout.pathY + 4, layout.pathFieldWidth, 20, Component.empty());
      this.directoryField.setMaxLength(4096);
      this.directoryField.setValue(this.directory.toString());
      this.addRenderableWidget(this.directoryField);
      this.loadEntries();
   }

   private LocalImagePickerScreen.PickerLayout layout() {
      int cardX = 20;
      int cardY = 12;
      int cardWidth = Math.max(1, this.width - 40);
      int cardHeight = Math.max(1, this.height - cardY * 2);
      int pathX = cardX + 16;
      int pathY = cardY + 32 + 6;
      int pathFieldWidth = Math.max(48, cardWidth - 32 - 56 - 54 - 16);
      int openX = pathX + pathFieldWidth + 6;
      int upX = openX + 56 + 8;
      int footerY = cardY + cardHeight - 36 + 4;
      int listTop = pathY + 28 + (this.status.isEmpty() ? 8 : 20);
      int listBottom = footerY - 8;
      int listHeight = Math.max(1, listBottom - listTop);
      int pageSize = Math.max(1, Math.min(10, (listHeight + 2) / 20));
      int rowHeight = Math.max(1, (listHeight - 2 * (pageSize - 1)) / pageSize);
      int buttonGroupWidth = 242;
      int buttonsX = cardX + cardWidth - 16 - buttonGroupWidth;
      return new LocalImagePickerScreen.PickerLayout(
         cardX, cardY, cardWidth, cardHeight, pathX, pathY, pathFieldWidth, openX, upX, listTop, listBottom, pageSize, rowHeight, footerY, buttonsX
      );
   }

   private int pageCount(LocalImagePickerScreen.PickerLayout layout) {
      return Math.max(1, (this.entries.size() + layout.pageSize - 1) / layout.pageSize);
   }

   private void loadEntries() {
      try (Stream<Path> children = Files.list(this.directory)) {
         this.entries = children.filter(path -> Files.isDirectory(path) || isSupportedMedia(path))
            .limit(5001L)
            .sorted(
               Comparator.<Path, Boolean>comparing(path -> !Files.isDirectory(path))
                  .thenComparing(path -> path.getFileName().toString(), String.CASE_INSENSITIVE_ORDER)
            )
            .toList();
         if (this.entries.size() > 5000) {
            this.entries = this.entries.subList(0, 5000);
            this.status = Component.translatable("picturewall.picker.too_many").getString();
         }

         if (this.entries.isEmpty() && this.status.isEmpty()) {
            this.status = Component.translatable("picturewall.picker.empty").getString();
         }
      } catch (SecurityException | IOException var6) {
         this.entries = List.of();
         this.status = Component.translatable("picturewall.picker.unreadable").getString();
         PictureWallMod.LOGGER.warn("Could not list images in directory {}", this.directory, var6);
      }
   }

   private static boolean isSupportedMedia(Path path) {
      String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
      return name.endsWith(".png")
         || name.endsWith(".jpg")
         || name.endsWith(".jpeg")
         || name.endsWith(".gif")
         || name.endsWith(".bmp")
         || name.endsWith(".tif")
         || name.endsWith(".tiff")
         || name.endsWith(".wbmp")
         || name.endsWith(".mp4");
   }

   private void select(Path entry, boolean isDirectory) {
      if (isDirectory) {
         Minecraft.getInstance().setScreen(new LocalImagePickerScreen(this.editor, entry));
      } else {
         this.editor.importImage(entry);
         this.returnToEditor();
      }
   }

   private void openEnteredDirectory() {
      try {
         Path entered = Path.of(this.directoryField.getValue()).toAbsolutePath().normalize();
         if (!Files.isDirectory(entered)) {
            this.status = Component.translatable("picturewall.picker.not_directory").getString();
            return;
         }

         Minecraft.getInstance().setScreen(new LocalImagePickerScreen(this.editor, entered));
      } catch (SecurityException | InvalidPathException var2) {
         this.status = Component.translatable("picturewall.picker.invalid_path").getString();
      }
   }

   private void goToParent() {
      Path parent = this.directory.getParent();
      if (parent != null) {
         Minecraft.getInstance().setScreen(new LocalImagePickerScreen(this.editor, parent));
      }
   }

   private void changePage(int newPage) {
      Minecraft.getInstance().setScreen(new LocalImagePickerScreen(this.editor, this.directory, newPage));
   }

   private void returnToEditor() {
      Minecraft.getInstance().setScreen(this.editor);
   }

   private void fillRounded(GuiGraphics context, int x, int y, int width, int height, int color) {
      context.fill(x + 1, y, x + width - 1, y + height, color);
      context.fill(x, y + 1, x + width, y + height - 1, color);
   }

   private void drawButton(
      GuiGraphics context, int x, int y, int buttonWidth, int buttonHeight, Component label, int mouseX, int mouseY, boolean primary, boolean enabled
   ) {
      boolean hovered = enabled && mouseX >= x && mouseX <= x + buttonWidth && mouseY >= y && mouseY <= y + buttonHeight;
      int background = !enabled ? -14144461 : (primary ? (hovered ? -11566139 : -12749898) : (hovered ? -12170154 : -13091515));
      int border = !enabled ? -13354687 : (primary ? -8144897 : -10327692);
      this.fillRounded(context, x, y, buttonWidth, buttonHeight, background);
      context.renderOutline(x, y, buttonWidth, buttonHeight, border);
      int textColor = enabled ? -1512720 : -8946297;
      context.drawString(this.font, label, x + (buttonWidth - this.font.width(label)) / 2, y + (buttonHeight - 9) / 2, textColor, false);
   }

   private void drawEntry(GuiGraphics context, LocalImagePickerScreen.PickerLayout layout, Path entry, int row, int mouseX, int mouseY) {
      int x = layout.cardX + 16;
      int y = layout.listTop + row * (layout.rowHeight + 2);
      int rowWidth = layout.cardWidth - 32;
      boolean hovered = mouseX >= x && mouseX <= x + rowWidth && mouseY >= y && mouseY <= y + layout.rowHeight;
      boolean isDirectory = Files.isDirectory(entry);
      String name = entry.getFileName().toString();
      String extension = name.toLowerCase(Locale.ROOT);
      String badge = isDirectory ? "DIR" : (extension.endsWith(".mp4") ? "MP4" : "IMG");
      int badgeColor = isDirectory ? -12490353 : (badge.equals("MP4") ? -9612405 : -12750243);
      this.fillRounded(context, x, y, rowWidth, layout.rowHeight, hovered ? -13617600 : -14407633);
      context.renderOutline(x, y, rowWidth, layout.rowHeight, hovered ? -8144897 : -13157049);
      this.fillRounded(context, x + 10, y + (layout.rowHeight - 16) / 2, 38, 16, badgeColor);
      context.drawString(this.font, Component.literal(badge), x + 10 + (38 - this.font.width(badge)) / 2, y + (layout.rowHeight - 9) / 2, -1, false);
      String label = this.font.plainSubstrByWidth(name, Math.max(12, rowWidth - 78));
      context.drawString(this.font, Component.literal(label), x + 58, y + (layout.rowHeight - 9) / 2, -1644049, false);
      context.drawString(
         this.font, Component.literal(isDirectory ? ">" : "+"), x + rowWidth - 16, y + (layout.rowHeight - 9) / 2, hovered ? -8144897 : -7761507, false
      );
   }

   public boolean mouseClicked(double mouseX, double mouseY, int button) {
      if (button != 0) {
         return super.mouseClicked(mouseX, mouseY, button);
      } else {
         LocalImagePickerScreen.PickerLayout layout = this.layout();
         int buttonY = layout.footerY;
         int previousX = layout.buttonsX;
         int nextX = previousX + 80;
         int doneX = nextX + 80;
         int currentPage = Math.min(this.page, this.pageCount(layout) - 1);
         if (mouseY >= (double)layout.pathY && mouseY <= (double)(layout.pathY + 28)) {
            if (mouseX >= (double)layout.openX && mouseX <= (double)(layout.openX + 56)) {
               this.openEnteredDirectory();
               return true;
            }

            if (mouseX >= (double)layout.upX && mouseX <= (double)(layout.upX + 54)) {
               this.goToParent();
               return true;
            }
         }

         if (mouseY >= (double)layout.listTop && mouseY <= (double)layout.listBottom) {
            int rowStep = layout.rowHeight + 2;
            int row = (int)(mouseY - (double)layout.listTop) / rowStep;
            int rowOffset = (int)(mouseY - (double)layout.listTop) % rowStep;
            int entryIndex = currentPage * layout.pageSize + row;
            if (rowOffset < layout.rowHeight && row < layout.pageSize && entryIndex < this.entries.size()) {
               Path entry = this.entries.get(entryIndex);
               this.select(entry, Files.isDirectory(entry));
               return true;
            }
         }

         if (mouseY >= (double)buttonY && mouseY <= (double)(buttonY + 24)) {
            if (mouseX >= (double)previousX && mouseX <= (double)(previousX + 72)) {
               if (currentPage > 0) {
                  this.changePage(currentPage - 1);
               }

               return true;
            }

            if (mouseX >= (double)nextX && mouseX <= (double)(nextX + 72)) {
               if (currentPage + 1 < this.pageCount(layout)) {
                  this.changePage(currentPage + 1);
               }

               return true;
            }

            if (mouseX >= (double)doneX && mouseX <= (double)(doneX + 82)) {
               this.returnToEditor();
               return true;
            }
         }

         return super.mouseClicked(mouseX, mouseY, button);
      }
   }

   public void render(GuiGraphics context, int mouseX, int mouseY, float delta) {
      context.fill(0, 0, this.width, this.height, -1727329006);
      LocalImagePickerScreen.PickerLayout layout = this.layout();
      this.fillRounded(context, layout.cardX, layout.cardY, layout.cardWidth, layout.cardHeight, -15263200);
      context.renderOutline(layout.cardX, layout.cardY, layout.cardWidth, layout.cardHeight, -12696756);
      context.fill(layout.cardX, layout.cardY, layout.cardX + layout.cardWidth, layout.cardY + 32, -14670805);
      context.drawString(this.font, this.title, layout.cardX + 16, layout.cardY + 13, -1, false);
      this.fillRounded(context, layout.pathX - 2, layout.pathY, layout.cardWidth - 28, 28, -14407633);
      context.renderOutline(layout.pathX - 2, layout.pathY, layout.cardWidth - 28, 28, -13157049);
      this.drawButton(context, layout.openX, layout.pathY + 3, 56, 22, Component.translatable("picturewall.picker.open"), mouseX, mouseY, true, true);
      this.drawButton(
         context,
         layout.upX,
         layout.pathY + 3,
         54,
         22,
         Component.translatable("picturewall.picker.up"),
         mouseX,
         mouseY,
         false,
         this.directory.getParent() != null
      );
      if (!this.status.isEmpty()) {
         String visibleStatus = this.font.plainSubstrByWidth(this.status, layout.cardWidth - 32);
         context.drawString(this.font, Component.literal(visibleStatus), layout.cardX + 16, layout.listTop - 13, -15253, false);
      }

      int currentPage = Math.min(this.page, this.pageCount(layout) - 1);
      int first = currentPage * layout.pageSize;
      int visibleEntries = Math.min(layout.pageSize, Math.max(0, this.entries.size() - first));
      if (visibleEntries == 0) {
         Component empty = Component.translatable("picturewall.picker.empty");
         context.drawString(
            this.font,
            empty,
            layout.cardX + (layout.cardWidth - this.font.width(empty)) / 2,
            layout.listTop + Math.max(0, (layout.listBottom - layout.listTop) / 2 - 4),
            -6445905,
            false
         );
      } else {
         for (int row = 0; row < visibleEntries; row++) {
            this.drawEntry(context, layout, this.entries.get(first + row), row, mouseX, mouseY);
         }
      }

      int pageCount = this.pageCount(layout);
      int previousX = layout.buttonsX;
      int nextX = previousX + 80;
      int doneX = nextX + 80;
      context.drawString(this.font, Component.literal(currentPage + 1 + " / " + pageCount), layout.cardX + 16, layout.footerY + 8, -4669236, false);
      this.drawButton(context, previousX, layout.footerY, 72, 24, Component.translatable("picturewall.picker.previous"), mouseX, mouseY, false, currentPage > 0);
      this.drawButton(
         context, nextX, layout.footerY, 72, 24, Component.translatable("picturewall.picker.next"), mouseX, mouseY, false, currentPage + 1 < pageCount
      );
      this.drawButton(context, doneX, layout.footerY, 82, 24, Component.translatable("gui.done"), mouseX, mouseY, true, true);
      this.directoryField.render(context, mouseX, mouseY, delta);
   }

   private static record PickerLayout(
      int cardX,
      int cardY,
      int cardWidth,
      int cardHeight,
      int pathX,
      int pathY,
      int pathFieldWidth,
      int openX,
      int upX,
      int listTop,
      int listBottom,
      int pageSize,
      int rowHeight,
      int footerY,
      int buttonsX
   ) {
   }
}
