package com.rong.picturewall;

import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

public class ImageCropScreen extends Screen {
   private static final int HANDLE_SIZE = 10;
   private static final int EDGE_HIT_DISTANCE = 9;
   private static final int CARD_MARGIN = 24;
   private static final int HEADER_HEIGHT = 36;
   private static final int FOOTER_HEIGHT = 42;
   private static final int PANEL_GAP = 16;
   private static final int PANEL_WIDTH = 220;
   private static final int SETTINGS_ROW_HEIGHT = 44;
   private static final int SETTINGS_ROW_CONTENT_HEIGHT = 34;
   private static final int COMPACT_PANEL_HEIGHT = 260;
   private static final int GROUP_PREVIEW_HEIGHT = 68;
   private static final int MAX_PREVIEW_FRAMES = 512;
   private final ImageSourceScreen parent;
   private final ImageCrop initialCrop;
   private final String source;
   private final ImageCropScreen.FrameGroup frameGroup;
   private int previewColumns;
   private int previewRows;
   private boolean[] placedCells = new boolean[0];
   private EditBox leftField;
   private EditBox topField;
   private EditBox rightField;
   private EditBox bottomField;
   private String error = "";
   private PictureTextureCache.Texture previewTexture;
   private int imageX;
   private int imageY;
   private int imageWidth;
   private int imageHeight;
   private ImageCropScreen.DragMode dragMode = ImageCropScreen.DragMode.NONE;
   private ImageCrop dragStartCrop;
   private double dragStartX;
   private double dragStartY;
   private ImageCropScreen.CropSide sliderSide = ImageCropScreen.CropSide.NONE;
   private int settingsScroll;
   private boolean aspectLocked;
   private int aspectTextureWidth;
   private int aspectTextureHeight;

   public ImageCropScreen(ImageSourceScreen parent, ImageCrop crop, String source) {
      super(Component.translatable("picturewall.crop.title"));
      this.parent = parent;
      this.initialCrop = crop;
      this.source = source;
      this.frameGroup = findFrameGroup(parent.getPos());
      this.previewColumns = this.frameGroup.layout.width(this.frameGroup.facing);
      this.previewRows = this.frameGroup.layout.height();
      this.updatePlacedCells();
      PictureTextureCache.retry(source);
   }

   private static ImageCropScreen.FrameGroup findFrameGroup(BlockPos pos) {
      Minecraft client = Minecraft.getInstance();
      if (client.level != null && client.level.getBlockEntity(pos) instanceof PictureFrameBlockEntity frame) {
         Direction facing = (Direction)frame.getBlockState().getValue(PictureFrameBlock.FACING);
         ConnectedFrameLayouts.Layout layout = ConnectedFrameLayouts.get(client.level, pos, frame.getSource(), frame.getCrop(), facing);
         return new ImageCropScreen.FrameGroup(layout, facing);
      } else {
         return new ImageCropScreen.FrameGroup(ConnectedFrameLayouts.Layout.single(pos), Direction.NORTH);
      }
   }

   private double frameAspect() {
      return (double)this.previewColumns / (double)this.previewRows;
   }

   protected void init() {
      ImageCropScreen.CropLayout layout = this.layout();
      int panelY = layout.panelY;
      int contentTop = this.settingsContentTop(layout);
      this.addCropField(layout.fieldX, panelY + contentTop, this.initialCrop.left(), field -> this.leftField = field);
      this.addCropField(layout.fieldX, panelY + contentTop + 44, this.initialCrop.top(), field -> this.topField = field);
      this.addCropField(layout.fieldX, panelY + contentTop + 88, this.initialCrop.right(), field -> this.rightField = field);
      this.addCropField(layout.fieldX, panelY + contentTop + 132, this.initialCrop.bottom(), field -> this.bottomField = field);
   }

   private void addCropField(int x, int y, int value, Consumer<EditBox> storeField) {
      EditBox field = new EditBox(this.font, x, y, 44, 20, Component.empty());
      field.setMaxLength(3);
      field.setValue(Integer.toString(value));
      field.setHint(Component.literal("0"));
      field.setResponder(ignored -> this.error = "");
      this.addRenderableWidget(field);
      storeField.accept(field);
   }

   private void reset() {
      this.setFields(ImageCrop.NONE);
      this.error = "";
   }

   private void setFields(ImageCrop crop) {
      this.leftField.setValue(Integer.toString(crop.left()));
      this.topField.setValue(Integer.toString(crop.top()));
      this.rightField.setValue(Integer.toString(crop.right()));
      this.bottomField.setValue(Integer.toString(crop.bottom()));
   }

   private ImageCrop readCrop() {
      try {
         ImageCrop crop = new ImageCrop(
            Integer.parseInt(this.leftField.getValue()),
            Integer.parseInt(this.topField.getValue()),
            Integer.parseInt(this.rightField.getValue()),
            Integer.parseInt(this.bottomField.getValue())
         );
         return crop.isValid() ? crop : null;
      } catch (NumberFormatException var2) {
         return null;
      }
   }

   private void apply() {
      ImageCrop crop = this.readCrop();
      if (crop == null) {
         this.error = Component.translatable("picturewall.crop.invalid").getString();
      } else {
         if (this.aspectLocked) {
            crop = this.fitToFrameAspect(crop);
            this.setFields(crop);
         }

         this.parent.setCrop(crop);
         Minecraft.getInstance().setScreen(this.parent);
      }
   }

   private ImageCrop fitToFrameAspect(ImageCrop crop) {
      double imageAspect = this.previewTexture == null ? 1.0 : (double)this.previewTexture.width() / (double)this.previewTexture.height();
      int selectionWidth = 100 - crop.left() - crop.right();
      int selectionHeight = 100 - crop.top() - crop.bottom();
      if (imageAspect * (double)selectionWidth / (double)selectionHeight > this.frameAspect()) {
         selectionWidth = clamp((int)Math.round((double)selectionHeight * this.frameAspect() / imageAspect), 1, 99);
      } else {
         selectionHeight = clamp((int)Math.round((double)selectionWidth * imageAspect / this.frameAspect()), 1, 99);
      }

      double centerX = (double)(crop.left() + 100 - crop.right()) / 2.0;
      double centerY = (double)(crop.top() + 100 - crop.bottom()) / 2.0;
      int left = clamp((int)Math.round(centerX - (double)selectionWidth / 2.0), 0, 99 - selectionWidth);
      int top = clamp((int)Math.round(centerY - (double)selectionHeight / 2.0), 0, 99 - selectionHeight);
      return new ImageCrop(left, top, 100 - left - selectionWidth, 100 - top - selectionHeight);
   }

   private void toggleAspectLock() {
      this.aspectLocked = !this.aspectLocked;
      if (this.aspectLocked) {
         this.applyAspectLockToFields();
      }

      this.error = "";
   }

   private void applyAspectLockToFields() {
      ImageCrop crop = this.fitToFrameAspect(this.currentCropOrInitial());
      this.setFields(crop);
      if (this.previewTexture != null) {
         this.aspectTextureWidth = this.previewTexture.width();
         this.aspectTextureHeight = this.previewTexture.height();
      }
   }

   private void updatePreviewBounds(int maxWidth, int maxHeight) {
      this.imageWidth = maxWidth;
      this.imageHeight = maxHeight;
      if (this.previewTexture != null) {
         double scale = Math.min((double)maxWidth / (double)this.previewTexture.width(), (double)maxHeight / (double)this.previewTexture.height());
         this.imageWidth = Math.max(1, (int)Math.round((double)this.previewTexture.width() * scale));
         this.imageHeight = Math.max(1, (int)Math.round((double)this.previewTexture.height() * scale));
      }
   }

   private ImageCropScreen.CropLayout layout() {
      int cardX = 24;
      int cardY = 12;
      int cardWidth = Math.max(1, this.width - 48);
      int cardHeight = Math.max(1, this.height - cardY * 2);
      int bodyY = cardY + 36 + 8;
      int bodyHeight = Math.max(1, cardHeight - 36 - 42 - 16);
      int panelWidth = Math.min(220, Math.max(180, cardWidth / 3));
      int previewWidth = cardWidth - panelWidth - 16 - 32;
      int previewX = cardX + 16;
      int panelX = previewX + previewWidth + 16;
      int footerY = cardY + cardHeight - 42 + 7;
      return new ImageCropScreen.CropLayout(
         cardX, cardY, cardWidth, cardHeight, previewX, bodyY, previewWidth, bodyHeight, panelX, bodyY, panelWidth, panelX + panelWidth - 72, footerY
      );
   }

   private void updateFieldPositions(ImageCropScreen.CropLayout layout) {
      int firstRowY = layout.panelY + this.settingsContentTop(layout) - this.settingsScroll;
      this.leftField.setY(firstRowY);
      this.topField.setY(firstRowY + 44);
      this.rightField.setY(firstRowY + 88);
      this.bottomField.setY(firstRowY + 132);
   }

   private int maxSettingsScroll(ImageCropScreen.CropLayout layout) {
      return Math.max(0, this.settingsContentBottom(layout) - (layout.previewHeight - 8));
   }

   private boolean showsGroupPreview(ImageCropScreen.CropLayout layout) {
      return layout.previewHeight >= 260;
   }

   private int settingsContentTop(ImageCropScreen.CropLayout layout) {
      return this.showsGroupPreview(layout) ? 200 : 68;
   }

   private int settingsContentBottom(ImageCropScreen.CropLayout layout) {
      return this.settingsContentTop(layout) + 132 + 34;
   }

   private int aspectButtonY(ImageCropScreen.CropLayout layout) {
      return layout.panelY + (this.showsGroupPreview(layout) ? 168 : 34);
   }

   private void adjustPreviewLayout(boolean columns, int delta) {
      int current = columns ? this.previewColumns : this.previewRows;
      int maximum = columns ? Math.max(current, 512 / this.previewRows) : Math.max(current, 512 / this.previewColumns);
      int updated = clamp(current + delta, 1, maximum);
      if (columns) {
         this.previewColumns = updated;
      } else {
         this.previewRows = updated;
      }

      this.updatePlacedCells();
      if (this.aspectLocked) {
         this.applyAspectLockToFields();
      }
   }

   private void updatePlacedCells() {
      this.placedCells = new boolean[this.previewColumns * this.previewRows];
      ConnectedFrameLayouts.Layout layout = this.frameGroup.layout;
      if (this.previewColumns == layout.width(this.frameGroup.facing) && this.previewRows == layout.height()) {
         for (BlockPos pos : layout.members()) {
            int column = layout.column(pos, this.frameGroup.facing);
            int row = layout.row(pos);
            if (column >= 0 && column < this.previewColumns && row >= 0 && row < this.previewRows) {
               this.placedCells[row * this.previewColumns + column] = true;
            }
         }
      } else {
         int placed = Math.min(this.placedCells.length, layout.members().size());

         for (int index = 0; index < placed; index++) {
            this.placedCells[index] = true;
         }
      }
   }

   private boolean isPreviewCellPlaced(int column, int row) {
      int index = row * this.previewColumns + column;
      return index >= 0 && index < this.placedCells.length && this.placedCells[index];
   }

   private void overlayUnplacedCells(GuiGraphics context, int left, int top, int right, int bottom) {
      for (int row = 0; row < this.previewRows; row++) {
         for (int column = 0; column < this.previewColumns; column++) {
            if (!this.isPreviewCellPlaced(column, row)) {
               int cellLeft = left + (right - left) * column / this.previewColumns;
               int cellRight = left + (right - left) * (column + 1) / this.previewColumns;
               int cellTop = top + (bottom - top) * row / this.previewRows;
               int cellBottom = top + (bottom - top) * (row + 1) / this.previewRows;
               context.fill(cellLeft, cellTop, cellRight, cellBottom, -868926910);
            }
         }
      }
   }

   private void drawGridLines(GuiGraphics context, int left, int top, int right, int bottom, int color) {
      for (int column = 1; column < this.previewColumns; column++) {
         int x = left + (right - left) * column / this.previewColumns;
         context.fill(x, top, x + 1, bottom, color);
      }

      for (int row = 1; row < this.previewRows; row++) {
         int y = top + (bottom - top) * row / this.previewRows;
         context.fill(left, y, right, y + 1, color);
      }
   }

   private void fillRounded(GuiGraphics context, int x, int y, int width, int height, int color) {
      context.fill(x + 1, y, x + width - 1, y + height, color);
      context.fill(x, y + 1, x + width, y + height - 1, color);
   }

   private void renderPreview(GuiGraphics context, int boxX, int boxY, int boxWidth, int boxHeight, ImageCrop crop) {
      this.fillRounded(context, boxX - 1, boxY - 1, boxWidth + 2, boxHeight + 2, -15658216);
      context.renderOutline(boxX - 1, boxY - 1, boxWidth + 2, boxHeight + 2, -13354687);
      this.updatePreviewBounds(boxWidth - 16, boxHeight - 16);
      this.imageX = boxX + (boxWidth - this.imageWidth) / 2;
      this.imageY = boxY + (boxHeight - this.imageHeight) / 2;
      if (this.previewTexture == null) {
         String key = PictureTextureCache.hasFailed(this.source) ? "picturewall.crop.preview_failed" : "picturewall.crop.preview_loading";
         Component message = Component.translatable(key);
         context.drawString(this.font, message, boxX + (boxWidth - this.font.width(message)) / 2, boxY + boxHeight / 2 - 4, -1578256, false);
      } else {
         ResourceLocation texture = this.previewTexture.id();
         context.blit(
            texture,
            this.imageX,
            this.imageY,
            this.imageWidth,
            this.imageHeight,
            0.0F,
            0.0F,
            this.previewTexture.width(),
            this.previewTexture.height(),
            this.previewTexture.width(),
            this.previewTexture.height()
         );
         int left = this.imageX + this.imageWidth * crop.left() / 100;
         int top = this.imageY + this.imageHeight * crop.top() / 100;
         int right = this.imageX + this.imageWidth * (100 - crop.right()) / 100;
         int bottom = this.imageY + this.imageHeight * (100 - crop.bottom()) / 100;
         context.fill(this.imageX, this.imageY, this.imageX + this.imageWidth, top, -1442313715);
         context.fill(this.imageX, bottom, this.imageX + this.imageWidth, this.imageY + this.imageHeight, -1442313715);
         context.fill(this.imageX, top, left, bottom, -1442313715);
         context.fill(right, top, this.imageX + this.imageWidth, bottom, -1442313715);
         this.overlayUnplacedCells(context, left, top, right, bottom);
         this.drawGridLines(context, left, top, right, bottom, 1728053247);
         context.renderOutline(left, top, right - left, bottom - top, -8144897);
         this.drawHandle(context, left, top);
         this.drawHandle(context, right, top);
         this.drawHandle(context, left, bottom);
         this.drawHandle(context, right, bottom);
      }
   }

   private void renderGroupPreview(GuiGraphics context, ImageCropScreen.CropLayout layout, ImageCrop crop) {
      Component label = Component.translatable("picturewall.crop.group_preview", new Object[]{this.previewColumns, this.previewRows, this.previewFrameCount()});
      context.drawString(this.font, label, layout.panelX + 12, layout.panelY + 34, -2630944, false);
      int boxX = layout.panelX + 12;
      int boxY = layout.panelY + 50;
      int boxWidth = layout.panelWidth - 24;
      int boxHeight = 68;
      this.fillRounded(context, boxX, boxY, boxWidth, boxHeight, -15658216);
      context.renderOutline(boxX, boxY, boxWidth, boxHeight, -13354687);
      this.drawPreviewLayoutControl(context, layout, layout.panelY + 122, "picturewall.crop.preview_columns", this.previewColumns);
      this.drawPreviewLayoutControl(context, layout, layout.panelY + 144, "picturewall.crop.preview_rows", this.previewRows);
      if (this.previewTexture == null) {
         Component message = Component.translatable(
            PictureTextureCache.hasFailed(this.source) ? "picturewall.crop.preview_failed" : "picturewall.crop.preview_loading"
         );
         context.drawString(this.font, message, boxX + (boxWidth - this.font.width(message)) / 2, boxY + boxHeight / 2 - 4, -1578256, false);
      } else {
         double minU = (double)crop.left() / 100.0;
         double minV = (double)crop.top() / 100.0;
         double maxU = 1.0 - (double)crop.right() / 100.0;
         double maxV = 1.0 - (double)crop.bottom() / 100.0;
         double imageAspect = (double)this.previewTexture.width() * (maxU - minU) / ((double)this.previewTexture.height() * (maxV - minV));
         double aspect = this.frameAspect();
         if (imageAspect > aspect) {
            double visibleWidth = (maxV - minV) * aspect * (double)this.previewTexture.height() / (double)this.previewTexture.width();
            minU += (maxU - minU - visibleWidth) / 2.0;
            maxU = minU + visibleWidth;
         } else if (imageAspect < aspect) {
            double visibleHeight = (maxU - minU) * (double)this.previewTexture.width() / (aspect * (double)this.previewTexture.height());
            minV += (maxV - minV - visibleHeight) / 2.0;
            maxV = minV + visibleHeight;
         }

         int innerWidth = boxWidth - 8;
         int innerHeight = boxHeight - 8;
         double scale = Math.min((double)innerWidth / aspect, (double)innerHeight);
         int imageWidth = Math.max(1, (int)Math.round(scale * aspect));
         int imageHeight = Math.max(1, (int)Math.round(scale));
         int imageX = boxX + (boxWidth - imageWidth) / 2;
         int imageY = boxY + (boxHeight - imageHeight) / 2;
         int sourceX = clamp((int)Math.round(minU * (double)this.previewTexture.width()), 0, this.previewTexture.width() - 1);
         int sourceY = clamp((int)Math.round(minV * (double)this.previewTexture.height()), 0, this.previewTexture.height() - 1);
         int sourceWidth = clamp((int)Math.round((maxU - minU) * (double)this.previewTexture.width()), 1, this.previewTexture.width() - sourceX);
         int sourceHeight = clamp((int)Math.round((maxV - minV) * (double)this.previewTexture.height()), 1, this.previewTexture.height() - sourceY);
         context.blit(
            this.previewTexture.id(),
            imageX,
            imageY,
            imageWidth,
            imageHeight,
            (float)sourceX,
            (float)sourceY,
            sourceWidth,
            sourceHeight,
            this.previewTexture.width(),
            this.previewTexture.height()
         );
         this.overlayUnplacedCells(context, imageX, imageY, imageX + imageWidth, imageY + imageHeight);
         this.drawGridLines(context, imageX, imageY, imageX + imageWidth, imageY + imageHeight, -1426063361);
         context.renderOutline(imageX, imageY, imageWidth, imageHeight, -8144897);
      }
   }

   private int previewFrameCount() {
      return this.previewColumns == this.frameGroup.layout.width(this.frameGroup.facing) && this.previewRows == this.frameGroup.layout.height()
         ? this.frameGroup.layout.members().size()
         : this.previewColumns * this.previewRows;
   }

   private void drawPreviewLayoutControl(GuiGraphics context, ImageCropScreen.CropLayout layout, int y, String labelKey, int value) {
      context.drawString(this.font, Component.translatable(labelKey), layout.panelX + 12, y + 5, -2630944, false);
      int right = layout.panelX + layout.panelWidth - 12;
      this.drawActionButton(context, right - 18, y, 18, 18, Component.literal("+"), -1, -1, false);
      context.drawString(this.font, Component.literal(Integer.toString(value)), right - 38 - this.font.width(Integer.toString(value)) / 2, y + 5, -1, false);
      this.drawActionButton(context, right - 68, y, 18, 18, Component.literal("-"), -1, -1, false);
   }

   private void drawHandle(GuiGraphics context, int x, int y) {
      int half = 5;
      context.fill(x - half, y - half, x + half, y + half, -1);
      context.renderOutline(x - half, y - half, 10, 10, -11896648);
   }

   private ImageCrop currentCropOrInitial() {
      ImageCrop crop = this.readCrop();
      return crop == null ? this.initialCrop : crop;
   }

   private void renderSlider(GuiGraphics context, ImageCropScreen.CropLayout layout, String label, int row, int value) {
      int y = layout.panelY + this.settingsContentTop(layout) + row * 44 - this.settingsScroll;
      context.drawString(this.font, Component.translatable(label), layout.panelX + 12, y + 5, -2630944, false);
      context.drawString(this.font, Component.literal("%"), layout.fieldX + 46, y + 5, -6445905, false);
      int trackX = layout.panelX + 12;
      int trackY = y + 25;
      int trackWidth = layout.panelWidth - 24;
      this.fillRounded(context, trackX, trackY, trackWidth, 4, -13552065);
      int knobX = trackX + trackWidth * value / 99;
      this.fillRounded(context, trackX, trackY, knobX - trackX + 2, 4, -8144897);
      this.fillRounded(context, knobX - 4, trackY - 2, 8, 8, -1379588);
      context.renderOutline(knobX - 4, trackY - 2, 8, 8, -8144897);
      context.fill(trackX, y + 34, trackX + trackWidth, y + 34 + 1, -13354428);
   }

   private void drawActionButton(GuiGraphics context, int x, int y, int width, int height, Component label, int mouseX, int mouseY, boolean primary) {
      boolean hovered = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;
      int background = primary ? (hovered ? -11566139 : -12749898) : (hovered ? -12170154 : -13091515);
      this.fillRounded(context, x, y, width, height, background);
      context.renderOutline(x, y, width, height, primary ? -8144897 : -10327692);
      context.drawString(this.font, label, x + (width - this.font.width(label)) / 2, y + 8, primary ? -1 : -1512720, false);
   }

   public void render(GuiGraphics context, int mouseX, int mouseY, float delta) {
      PictureTextureCache.Texture texture = PictureTextureCache.get(this.source);
      if (texture != null) {
         this.previewTexture = texture;
      }

      if (this.aspectLocked
         && this.previewTexture != null
         && (this.aspectTextureWidth != this.previewTexture.width() || this.aspectTextureHeight != this.previewTexture.height())) {
         this.applyAspectLockToFields();
      }

      context.fill(0, 0, this.width, this.height, -1727329006);
      ImageCropScreen.CropLayout layout = this.layout();
      this.settingsScroll = clamp(this.settingsScroll, 0, this.maxSettingsScroll(layout));
      this.fillRounded(context, layout.cardX, layout.cardY, layout.cardWidth, layout.cardHeight, -15263200);
      context.renderOutline(layout.cardX, layout.cardY, layout.cardWidth, layout.cardHeight, -12696756);
      context.fill(layout.cardX, layout.cardY, layout.cardX + layout.cardWidth, layout.cardY + 36, -14670805);
      context.drawString(this.font, this.title, layout.cardX + 18, layout.cardY + 18, -1, false);
      if (this.width >= 680) {
         context.drawString(this.font, Component.translatable("picturewall.crop.hint"), layout.cardX + 116, layout.cardY + 19, -6445905, false);
      }

      this.renderPreview(context, layout.previewX, layout.previewY, layout.previewWidth, layout.previewHeight, this.currentCropOrInitial());
      this.fillRounded(context, layout.panelX, layout.panelY, layout.panelWidth, layout.previewHeight, -14670805);
      context.renderOutline(layout.panelX, layout.panelY, layout.panelWidth, layout.previewHeight, -12696756);
      context.drawString(this.font, Component.translatable("picturewall.crop.panel_title"), layout.panelX + 16, layout.panelY + 12, -1, false);
      if (this.showsGroupPreview(layout)) {
         this.renderGroupPreview(context, layout, this.currentCropOrInitial());
      }

      this.drawActionButton(
         context,
         layout.panelX + 12,
         this.aspectButtonY(layout),
         layout.panelWidth - 24,
         22,
         Component.translatable(this.aspectLocked ? "picturewall.crop.aspect_locked" : "picturewall.crop.aspect_lock"),
         mouseX,
         mouseY,
         this.aspectLocked
      );
      ImageCrop crop = this.currentCropOrInitial();
      int contentTop = layout.panelY + this.settingsContentTop(layout) - 8;
      int contentBottom = layout.panelY + layout.previewHeight - 8;
      context.enableScissor(layout.panelX + 6, contentTop, layout.panelX + layout.panelWidth - 8, contentBottom);
      this.renderSlider(context, layout, "picturewall.crop.left", 0, crop.left());
      this.renderSlider(context, layout, "picturewall.crop.top", 1, crop.top());
      this.renderSlider(context, layout, "picturewall.crop.right", 2, crop.right());
      this.renderSlider(context, layout, "picturewall.crop.bottom", 3, crop.bottom());
      this.updateFieldPositions(layout);
      this.leftField.render(context, mouseX, mouseY, delta);
      this.topField.render(context, mouseX, mouseY, delta);
      this.rightField.render(context, mouseX, mouseY, delta);
      this.bottomField.render(context, mouseX, mouseY, delta);
      context.disableScissor();
      int scrollTrackHeight = Math.max(1, contentBottom - contentTop);
      int contentHeight = this.settingsContentBottom(layout) - (this.settingsContentTop(layout) - 8);
      int thumbHeight = Math.max(12, scrollTrackHeight * scrollTrackHeight / Math.max(scrollTrackHeight, contentHeight));
      int thumbTravel = scrollTrackHeight - thumbHeight;
      int maxScroll = this.maxSettingsScroll(layout);
      int thumbY = contentTop + (maxScroll == 0 ? 0 : thumbTravel * this.settingsScroll / maxScroll);
      context.fill(layout.panelX + layout.panelWidth - 5, contentTop, layout.panelX + layout.panelWidth - 3, contentBottom, -13617600);
      context.fill(layout.panelX + layout.panelWidth - 5, thumbY, layout.panelX + layout.panelWidth - 3, thumbY + thumbHeight, -8144897);
      context.fill(layout.cardX, layout.cardY + layout.cardHeight - 42, layout.cardX + layout.cardWidth, layout.cardY + layout.cardHeight, -14670805);
      int buttonWidth = 104;
      int footerY = layout.footerY;
      int rightEdge = layout.cardX + layout.cardWidth - 18;
      this.drawActionButton(
         context, rightEdge - buttonWidth * 3 - 16, footerY, buttonWidth, 28, Component.translatable("picturewall.crop.reset"), mouseX, mouseY, false
      );
      this.drawActionButton(
         context,
         rightEdge - buttonWidth * 2 - 8,
         footerY,
         buttonWidth,
         28,
         Component.literal(Component.translatable("gui.cancel").getString()),
         mouseX,
         mouseY,
         false
      );
      this.drawActionButton(context, rightEdge - buttonWidth, footerY, buttonWidth, 28, Component.translatable("gui.done"), mouseX, mouseY, true);
      if (!this.error.isEmpty()) {
         context.drawString(this.font, this.error, (this.width - this.font.width(this.error)) / 2, layout.footerY - 12, -34953, false);
      }
   }

   public boolean mouseClicked(double mouseX, double mouseY, int button) {
      ImageCropScreen.CropLayout layout = this.layout();
      int rightEdge = layout.cardX + layout.cardWidth - 18;
      int buttonWidth = 104;
      int footerY = layout.footerY;
      if (button == 0) {
         if (this.showsGroupPreview(layout)) {
            int columnsY = layout.panelY + 122;
            int rowsY = layout.panelY + 144;
            if (mouseY >= (double)columnsY && mouseY <= (double)(columnsY + 18) || mouseY >= (double)rowsY && mouseY <= (double)(rowsY + 18)) {
               int right = layout.panelX + layout.panelWidth - 12;
               int controlY = mouseY <= (double)(columnsY + 18) ? columnsY : rowsY;
               boolean columns = controlY == columnsY;
               if (mouseX >= (double)(right - 68) && mouseX <= (double)(right - 50)) {
                  this.adjustPreviewLayout(columns, -1);
                  return true;
               }

               if (mouseX >= (double)(right - 18) && mouseX <= (double)right) {
                  this.adjustPreviewLayout(columns, 1);
                  return true;
               }
            }
         }

         int aspectButtonX = layout.panelX + 12;
         int lockButtonY = this.aspectButtonY(layout);
         if (mouseX >= (double)aspectButtonX
            && mouseX <= (double)(aspectButtonX + layout.panelWidth - 24)
            && mouseY >= (double)lockButtonY
            && mouseY <= (double)(lockButtonY + 22)) {
            this.toggleAspectLock();
            return true;
         }

         if (mouseX >= (double)(rightEdge - buttonWidth * 3 - 16)
            && mouseX <= (double)(rightEdge - buttonWidth * 2 - 16)
            && mouseY >= (double)footerY
            && mouseY <= (double)(footerY + 28)) {
            this.reset();
            return true;
         }

         if (mouseX >= (double)(rightEdge - buttonWidth * 2 - 8)
            && mouseX <= (double)(rightEdge - buttonWidth - 8)
            && mouseY >= (double)footerY
            && mouseY <= (double)(footerY + 28)) {
            Minecraft.getInstance().setScreen(this.parent);
            return true;
         }

         if (mouseX >= (double)(rightEdge - buttonWidth) && mouseX <= (double)rightEdge && mouseY >= (double)footerY && mouseY <= (double)(footerY + 28)) {
            this.apply();
            return true;
         }
      }

      if (button == 0) {
         this.sliderSide = this.pickSlider(layout, mouseX, mouseY);
         if (this.sliderSide != ImageCropScreen.CropSide.NONE) {
            this.updateSlider(mouseX);
            return true;
         }
      }

      if (button == 0
         && this.previewTexture != null
         && mouseX >= (double)this.imageX
         && mouseX <= (double)(this.imageX + this.imageWidth)
         && mouseY >= (double)this.imageY
         && mouseY <= (double)(this.imageY + this.imageHeight)) {
         ImageCrop crop = this.currentCropOrInitial();
         int left = this.imageX + this.imageWidth * crop.left() / 100;
         int top = this.imageY + this.imageHeight * crop.top() / 100;
         int rightx = this.imageX + this.imageWidth * (100 - crop.right()) / 100;
         int bottom = this.imageY + this.imageHeight * (100 - crop.bottom()) / 100;
         this.dragMode = this.pickDragMode(mouseX, mouseY, left, top, rightx, bottom);
         this.dragStartCrop = crop;
         this.dragStartX = mouseX;
         this.dragStartY = mouseY;
         return true;
      } else {
         return super.mouseClicked(mouseX, mouseY, button);
      }
   }

   private ImageCropScreen.CropSide pickSlider(ImageCropScreen.CropLayout layout, double mouseX, double mouseY) {
      int trackX = layout.panelX + 12;
      int trackWidth = layout.panelWidth - 24;
      int contentTop = layout.panelY + this.settingsContentTop(layout) - 8;
      int contentBottom = layout.panelY + layout.previewHeight - 8;

      for (int row = 0; row < 4; row++) {
         int trackY = layout.panelY + this.settingsContentTop(layout) + row * 44 - this.settingsScroll + 25;
         if (mouseX >= (double)(trackX - 4)
            && mouseX <= (double)(trackX + trackWidth + 4)
            && mouseY >= (double)(trackY - 4)
            && mouseY <= (double)(trackY + 6)
            && mouseY >= (double)contentTop
            && mouseY <= (double)contentBottom) {
            return ImageCropScreen.CropSide.values()[row + 1];
         }
      }

      return ImageCropScreen.CropSide.NONE;
   }

   private void updateSlider(double mouseX) {
      ImageCropScreen.CropLayout layout = this.layout();
      int trackX = layout.panelX + 12;
      int trackWidth = layout.panelWidth - 24;
      int value = (int)Math.round((mouseX - (double)trackX) * 99.0 / (double)trackWidth);
      value = clamp(value, 0, 99);
      ImageCrop crop = this.currentCropOrInitial();

      ImageCrop updated = switch (this.sliderSide) {
         case LEFT -> new ImageCrop(clamp(value, 0, 99 - crop.right()), crop.top(), crop.right(), crop.bottom());
         case TOP -> new ImageCrop(crop.left(), clamp(value, 0, 99 - crop.bottom()), crop.right(), crop.bottom());
         case RIGHT -> new ImageCrop(crop.left(), crop.top(), clamp(value, 0, 99 - crop.left()), crop.bottom());
         case BOTTOM -> new ImageCrop(crop.left(), crop.top(), crop.right(), clamp(value, 0, 99 - crop.top()));
         default -> crop;
      };
      if (updated.isValid()) {
         if (this.aspectLocked) {
            updated = this.fitToFrameAspect(updated);
         }

         this.setFields(updated);
         this.error = "";
      }
   }

   public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
      ImageCropScreen.CropLayout layout = this.layout();
      if (mouseX >= (double)layout.panelX
         && mouseX <= (double)(layout.panelX + layout.panelWidth)
         && mouseY >= (double)layout.panelY
         && mouseY <= (double)(layout.panelY + layout.previewHeight)) {
         this.settingsScroll = clamp(this.settingsScroll - (int)Math.round(verticalAmount * 18.0), 0, this.maxSettingsScroll(layout));
         this.updateFieldPositions(layout);
         return true;
      } else {
         return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
      }
   }

   private ImageCropScreen.DragMode pickDragMode(double x, double y, int left, int top, int right, int bottom) {
      boolean nearLeft = Math.abs(x - (double)left) <= 9.0;
      boolean nearRight = Math.abs(x - (double)right) <= 9.0;
      boolean nearTop = Math.abs(y - (double)top) <= 9.0;
      boolean nearBottom = Math.abs(y - (double)bottom) <= 9.0;
      if (nearLeft && nearTop) {
         return ImageCropScreen.DragMode.TOP_LEFT;
      } else if (nearRight && nearTop) {
         return ImageCropScreen.DragMode.TOP_RIGHT;
      } else if (nearLeft && nearBottom) {
         return ImageCropScreen.DragMode.BOTTOM_LEFT;
      } else if (nearRight && nearBottom) {
         return ImageCropScreen.DragMode.BOTTOM_RIGHT;
      } else if (nearLeft) {
         return ImageCropScreen.DragMode.LEFT;
      } else if (nearRight) {
         return ImageCropScreen.DragMode.RIGHT;
      } else if (nearTop) {
         return ImageCropScreen.DragMode.TOP;
      } else if (nearBottom) {
         return ImageCropScreen.DragMode.BOTTOM;
      } else if (x > (double)left && x < (double)right && y > (double)top && y < (double)bottom) {
         return ImageCropScreen.DragMode.MOVE;
      } else {
         double[] distances = new double[]{Math.abs(x - (double)left), Math.abs(y - (double)top), Math.abs(x - (double)right), Math.abs(y - (double)bottom)};
         int closest = 0;

         for (int i = 1; i < distances.length; i++) {
            if (distances[i] < distances[closest]) {
               closest = i;
            }
         }
         return switch (closest) {
            case 0 -> ImageCropScreen.DragMode.LEFT;
            case 1 -> ImageCropScreen.DragMode.TOP;
            case 2 -> ImageCropScreen.DragMode.RIGHT;
            default -> ImageCropScreen.DragMode.BOTTOM;
         };
      }
   }

   public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
      if (this.sliderSide != ImageCropScreen.CropSide.NONE && button == 0) {
         this.updateSlider(mouseX);
         return true;
      } else if (this.dragMode != ImageCropScreen.DragMode.NONE && button == 0 && this.dragStartCrop != null) {
         ImageCrop crop = this.draggedCrop(mouseX, mouseY);
         if (crop != null) {
            this.setFields(crop);
            this.error = "";
         }

         return true;
      } else {
         return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
      }
   }

   private ImageCrop draggedCrop(double mouseX, double mouseY) {
      int left = this.dragStartCrop.left();
      int top = this.dragStartCrop.top();
      int right = this.dragStartCrop.right();
      int bottom = this.dragStartCrop.bottom();
      int dx = (int)Math.round((mouseX - this.dragStartX) * 100.0 / (double)this.imageWidth);
      int dy = (int)Math.round((mouseY - this.dragStartY) * 100.0 / (double)this.imageHeight);
      switch (this.dragMode) {
         case LEFT:
         case TOP_LEFT:
         case BOTTOM_LEFT:
            left = clamp(left + dx, 0, 99 - right);
         case TOP:
         case BOTTOM:
         default:
            break;
         case RIGHT:
         case TOP_RIGHT:
         case BOTTOM_RIGHT:
            right = clamp(right - dx, 0, 99 - left);
      }

      switch (this.dragMode) {
         case TOP:
         case TOP_LEFT:
         case TOP_RIGHT:
            top = clamp(top + dy, 0, 99 - bottom);
         case RIGHT:
         default:
            break;
         case BOTTOM:
         case BOTTOM_LEFT:
         case BOTTOM_RIGHT:
            bottom = clamp(bottom - dy, 0, 99 - top);
      }

      if (this.dragMode == ImageCropScreen.DragMode.MOVE) {
         int horizontalDelta = clamp(dx, -left, right);
         left += horizontalDelta;
         right -= horizontalDelta;
         int verticalDelta = clamp(dy, -top, bottom);
         top += verticalDelta;
         bottom -= verticalDelta;
      }

      ImageCrop crop = new ImageCrop(left, top, right, bottom);
      return this.aspectLocked && this.dragMode != ImageCropScreen.DragMode.MOVE ? this.fitToFrameAspect(crop) : crop;
   }

   private static int clamp(int value, int min, int max) {
      return Math.max(min, Math.min(max, value));
   }

   public boolean mouseReleased(double mouseX, double mouseY, int button) {
      if (button != 0 || this.dragMode == ImageCropScreen.DragMode.NONE && this.sliderSide == ImageCropScreen.CropSide.NONE) {
         return super.mouseReleased(mouseX, mouseY, button);
      } else {
         this.dragMode = ImageCropScreen.DragMode.NONE;
         this.sliderSide = ImageCropScreen.CropSide.NONE;
         this.dragStartCrop = null;
         return true;
      }
   }

   private static record CropLayout(
      int cardX,
      int cardY,
      int cardWidth,
      int cardHeight,
      int previewX,
      int previewY,
      int previewWidth,
      int previewHeight,
      int panelX,
      int panelY,
      int panelWidth,
      int fieldX,
      int footerY
   ) {
   }

   private static enum CropSide {
      NONE,
      LEFT,
      TOP,
      RIGHT,
      BOTTOM;
   }

   private static enum DragMode {
      NONE,
      LEFT,
      TOP,
      RIGHT,
      BOTTOM,
      TOP_LEFT,
      TOP_RIGHT,
      BOTTOM_LEFT,
      BOTTOM_RIGHT,
      MOVE;
   }

   private static record FrameGroup(ConnectedFrameLayouts.Layout layout, Direction facing) {
   }
}
