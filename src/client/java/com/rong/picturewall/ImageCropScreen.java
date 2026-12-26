package com.rong.picturewall;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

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
	private final FrameGroup frameGroup;
	private int previewColumns;
	private int previewRows;
	private boolean[] placedCells = new boolean[0];
	private TextFieldWidget leftField;
	private TextFieldWidget topField;
	private TextFieldWidget rightField;
	private TextFieldWidget bottomField;
	private String error = "";
	private PictureTextureCache.Texture previewTexture;
	private int imageX;
	private int imageY;
	private int imageWidth;
	private int imageHeight;
	private DragMode dragMode = DragMode.NONE;
	private ImageCrop dragStartCrop;
	private double dragStartX;
	private double dragStartY;
	private CropSide sliderSide = CropSide.NONE;
	private int settingsScroll;
	private boolean aspectLocked;
	private int aspectTextureWidth;
	private int aspectTextureHeight;

	public ImageCropScreen(ImageSourceScreen parent, ImageCrop crop, String source) {
		super(Text.translatable("picturewall.crop.title"));
		this.parent = parent;
		this.initialCrop = crop;
		this.source = source;
		this.frameGroup = findFrameGroup(parent.getPos());
		this.previewColumns = frameGroup.layout.width(frameGroup.facing);
		this.previewRows = frameGroup.layout.height();
		updatePlacedCells();
		PictureTextureCache.retry(source);
	}

	private static FrameGroup findFrameGroup(BlockPos pos) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.world != null && client.world.getBlockEntity(pos) instanceof PictureFrameBlockEntity frame) {
			Direction facing = frame.getCachedState().get(PictureFrameBlock.FACING);
			ConnectedFrameLayouts.Layout layout = ConnectedFrameLayouts.get(client.world, pos,
					frame.getSource(), frame.getCrop(), facing);
			return new FrameGroup(layout, facing);
		}
		return new FrameGroup(ConnectedFrameLayouts.Layout.single(pos), Direction.NORTH);
	}

	private double frameAspect() {
		return (double) previewColumns / previewRows;
	}

	@Override
	protected void init() {
		CropLayout layout = layout();
		int panelY = layout.panelY;
		int contentTop = settingsContentTop(layout);
		addCropField(layout.fieldX, panelY + contentTop, initialCrop.left(), field -> leftField = field);
		addCropField(layout.fieldX, panelY + contentTop + SETTINGS_ROW_HEIGHT,
				initialCrop.top(), field -> topField = field);
		addCropField(layout.fieldX, panelY + contentTop + SETTINGS_ROW_HEIGHT * 2,
				initialCrop.right(), field -> rightField = field);
		addCropField(layout.fieldX, panelY + contentTop + SETTINGS_ROW_HEIGHT * 3,
				initialCrop.bottom(), field -> bottomField = field);
	}

	private void addCropField(int x, int y, int value,
			java.util.function.Consumer<TextFieldWidget> storeField) {
		TextFieldWidget field = new TextFieldWidget(textRenderer, x, y, 44, 20, Text.empty());
		field.setMaxLength(3);
		field.setText(Integer.toString(value));
		field.setPlaceholder(Text.literal("0"));
		field.setChangedListener(ignored -> error = "");
		addDrawableChild(field);
		storeField.accept(field);
	}

	private void reset() {
		setFields(ImageCrop.NONE);
		error = "";
	}

	private void setFields(ImageCrop crop) {
		leftField.setText(Integer.toString(crop.left()));
		topField.setText(Integer.toString(crop.top()));
		rightField.setText(Integer.toString(crop.right()));
		bottomField.setText(Integer.toString(crop.bottom()));
	}

	private ImageCrop readCrop() {
		try {
			ImageCrop crop = new ImageCrop(
					Integer.parseInt(leftField.getText()),
					Integer.parseInt(topField.getText()),
					Integer.parseInt(rightField.getText()),
					Integer.parseInt(bottomField.getText())
			);
			return crop.isValid() ? crop : null;
		} catch (NumberFormatException exception) {
			return null;
		}
	}

	private void apply() {
		ImageCrop crop = readCrop();
		if (crop == null) {
			error = Text.translatable("picturewall.crop.invalid").getString();
			return;
		}
		if (aspectLocked) {
			crop = fitToFrameAspect(crop);
			setFields(crop);
		}
		parent.setCrop(crop);
		MinecraftClient.getInstance().setScreen(parent);
	}

	private ImageCrop fitToFrameAspect(ImageCrop crop) {
		double imageAspect = previewTexture == null ? 1.0
				: (double) previewTexture.width() / previewTexture.height();
		int selectionWidth = 100 - crop.left() - crop.right();
		int selectionHeight = 100 - crop.top() - crop.bottom();
		if (imageAspect * selectionWidth / selectionHeight > frameAspect()) {
			selectionWidth = clamp((int) Math.round(selectionHeight * frameAspect() / imageAspect), 1, 99);
		} else {
			selectionHeight = clamp((int) Math.round(selectionWidth * imageAspect / frameAspect()), 1, 99);
		}
		double centerX = (crop.left() + 100 - crop.right()) / 2.0;
		double centerY = (crop.top() + 100 - crop.bottom()) / 2.0;
		int left = clamp((int) Math.round(centerX - selectionWidth / 2.0), 0, 99 - selectionWidth);
		int top = clamp((int) Math.round(centerY - selectionHeight / 2.0), 0, 99 - selectionHeight);
		return new ImageCrop(left, top, 100 - left - selectionWidth, 100 - top - selectionHeight);
	}

	private void toggleAspectLock() {
		aspectLocked = !aspectLocked;
		if (aspectLocked) {
			applyAspectLockToFields();
		}
		error = "";
	}

	private void applyAspectLockToFields() {
		ImageCrop crop = fitToFrameAspect(currentCropOrInitial());
		setFields(crop);
		if (previewTexture != null) {
			aspectTextureWidth = previewTexture.width();
			aspectTextureHeight = previewTexture.height();
		}
	}

	private void updatePreviewBounds(int maxWidth, int maxHeight) {
		imageWidth = maxWidth;
		imageHeight = maxHeight;
		if (previewTexture == null) {
			return;
		}
		double scale = Math.min((double) maxWidth / previewTexture.width(),
				(double) maxHeight / previewTexture.height());
		imageWidth = Math.max(1, (int) Math.round(previewTexture.width() * scale));
		imageHeight = Math.max(1, (int) Math.round(previewTexture.height() * scale));
	}

	private CropLayout layout() {
		int cardX = CARD_MARGIN;
		int cardY = 12;
		int cardWidth = Math.max(1, width - CARD_MARGIN * 2);
		int cardHeight = Math.max(1, height - cardY * 2);
		int bodyY = cardY + HEADER_HEIGHT + 8;
		int bodyHeight = Math.max(1, cardHeight - HEADER_HEIGHT - FOOTER_HEIGHT - 16);
		int panelWidth = Math.min(PANEL_WIDTH, Math.max(180, cardWidth / 3));
		int previewWidth = cardWidth - panelWidth - PANEL_GAP - 32;
		int previewX = cardX + 16;
		int previewY = bodyY;
		int previewHeight = bodyHeight;
		int panelX = previewX + previewWidth + PANEL_GAP;
		int panelY = bodyY;
		int footerY = cardY + cardHeight - FOOTER_HEIGHT + 7;
		return new CropLayout(cardX, cardY, cardWidth, cardHeight,
				previewX, previewY, previewWidth, previewHeight,
				panelX, panelY, panelWidth, panelX + panelWidth - 72, footerY);
	}

	private void updateFieldPositions(CropLayout layout) {
		int firstRowY = layout.panelY + settingsContentTop(layout) - settingsScroll;
		leftField.setY(firstRowY);
		topField.setY(firstRowY + SETTINGS_ROW_HEIGHT);
		rightField.setY(firstRowY + SETTINGS_ROW_HEIGHT * 2);
		bottomField.setY(firstRowY + SETTINGS_ROW_HEIGHT * 3);
	}

	private int maxSettingsScroll(CropLayout layout) {
		return Math.max(0, settingsContentBottom(layout) - (layout.previewHeight - 8));
	}

	private boolean showsGroupPreview(CropLayout layout) {
		return layout.previewHeight >= COMPACT_PANEL_HEIGHT;
	}

	private int settingsContentTop(CropLayout layout) {
		return showsGroupPreview(layout) ? 200 : 68;
	}

	private int settingsContentBottom(CropLayout layout) {
		return settingsContentTop(layout) + SETTINGS_ROW_HEIGHT * 3 + SETTINGS_ROW_CONTENT_HEIGHT;
	}

	private int aspectButtonY(CropLayout layout) {
		return layout.panelY + (showsGroupPreview(layout) ? 168 : 34);
	}

	private void adjustPreviewLayout(boolean columns, int delta) {
		int current = columns ? previewColumns : previewRows;
		int maximum = columns
				? Math.max(current, MAX_PREVIEW_FRAMES / previewRows)
				: Math.max(current, MAX_PREVIEW_FRAMES / previewColumns);
		int updated = clamp(current + delta, 1, maximum);
		if (columns) {
			previewColumns = updated;
		} else {
			previewRows = updated;
		}
		updatePlacedCells();
		if (aspectLocked) {
			applyAspectLockToFields();
		}
	}

	private void updatePlacedCells() {
		placedCells = new boolean[previewColumns * previewRows];
		ConnectedFrameLayouts.Layout layout = frameGroup.layout;
		if (previewColumns == layout.width(frameGroup.facing) && previewRows == layout.height()) {
			for (BlockPos pos : layout.members()) {
				int column = layout.column(pos, frameGroup.facing);
				int row = layout.row(pos);
				if (column >= 0 && column < previewColumns && row >= 0 && row < previewRows) {
					placedCells[row * previewColumns + column] = true;
				}
			}
			return;
		}
		int placed = Math.min(placedCells.length, layout.members().size());
		for (int index = 0; index < placed; index++) {
			placedCells[index] = true;
		}
	}

	private boolean isPreviewCellPlaced(int column, int row) {
		int index = row * previewColumns + column;
		return index >= 0 && index < placedCells.length && placedCells[index];
	}

	private void overlayUnplacedCells(DrawContext context, int left, int top, int right, int bottom) {
		for (int row = 0; row < previewRows; row++) {
			for (int column = 0; column < previewColumns; column++) {
				if (isPreviewCellPlaced(column, row)) {
					continue;
				}
				int cellLeft = left + (right - left) * column / previewColumns;
				int cellRight = left + (right - left) * (column + 1) / previewColumns;
				int cellTop = top + (bottom - top) * row / previewRows;
				int cellBottom = top + (bottom - top) * (row + 1) / previewRows;
				context.fill(cellLeft, cellTop, cellRight, cellBottom, 0xCC353A42);
			}
		}
	}

	private void drawGridLines(DrawContext context, int left, int top, int right, int bottom, int color) {
		for (int column = 1; column < previewColumns; column++) {
			int x = left + (right - left) * column / previewColumns;
			context.fill(x, top, x + 1, bottom, color);
		}
		for (int row = 1; row < previewRows; row++) {
			int y = top + (bottom - top) * row / previewRows;
			context.fill(left, y, right, y + 1, color);
		}
	}

	private void fillRounded(DrawContext context, int x, int y, int width, int height, int color) {
		context.fill(x + 1, y, x + width - 1, y + height, color);
		context.fill(x, y + 1, x + width, y + height - 1, color);
	}

	private void renderPreview(DrawContext context, int boxX, int boxY, int boxWidth, int boxHeight,
			ImageCrop crop) {
		fillRounded(context, boxX - 1, boxY - 1, boxWidth + 2, boxHeight + 2, 0xFF111318);
		context.drawBorder(boxX - 1, boxY - 1, boxWidth + 2, boxHeight + 2, 0xFF343941);
		updatePreviewBounds(boxWidth - 16, boxHeight - 16);
		imageX = boxX + (boxWidth - imageWidth) / 2;
		imageY = boxY + (boxHeight - imageHeight) / 2;

		if (previewTexture == null) {
			String key = PictureTextureCache.hasFailed(source)
					? "picturewall.crop.preview_failed" : "picturewall.crop.preview_loading";
			Text message = Text.translatable(key);
			context.drawText(textRenderer, message,
					boxX + (boxWidth - textRenderer.getWidth(message)) / 2,
					boxY + boxHeight / 2 - 4, 0xFFE7EAF0, false);
			return;
		}

		Identifier texture = previewTexture.id();
		context.drawTexture(texture, imageX, imageY, imageWidth, imageHeight,
				0.0F, 0.0F, previewTexture.width(), previewTexture.height(),
				previewTexture.width(), previewTexture.height());

		int left = imageX + imageWidth * crop.left() / 100;
		int top = imageY + imageHeight * crop.top() / 100;
		int right = imageX + imageWidth * (100 - crop.right()) / 100;
		int bottom = imageY + imageHeight * (100 - crop.bottom()) / 100;
		context.fill(imageX, imageY, imageX + imageWidth, top, 0xAA080A0D);
		context.fill(imageX, bottom, imageX + imageWidth, imageY + imageHeight, 0xAA080A0D);
		context.fill(imageX, top, left, bottom, 0xAA080A0D);
		context.fill(right, top, imageX + imageWidth, bottom, 0xAA080A0D);
		overlayUnplacedCells(context, left, top, right, bottom);
		drawGridLines(context, left, top, right, bottom, 0x66FFFFFF);
		context.drawBorder(left, top, right - left, bottom - top, 0xFF83B7FF);
		drawHandle(context, left, top);
		drawHandle(context, right, top);
		drawHandle(context, left, bottom);
		drawHandle(context, right, bottom);
	}

	private void renderGroupPreview(DrawContext context, CropLayout layout, ImageCrop crop) {
		Text label = Text.translatable("picturewall.crop.group_preview",
				previewColumns, previewRows, previewFrameCount());
		context.drawText(textRenderer, label, layout.panelX + 12, layout.panelY + 34, 0xFFD7DAE0, false);

		int boxX = layout.panelX + 12;
		int boxY = layout.panelY + 50;
		int boxWidth = layout.panelWidth - 24;
		int boxHeight = GROUP_PREVIEW_HEIGHT;
		fillRounded(context, boxX, boxY, boxWidth, boxHeight, 0xFF111318);
		context.drawBorder(boxX, boxY, boxWidth, boxHeight, 0xFF343941);
		drawPreviewLayoutControl(context, layout, layout.panelY + 122,
				"picturewall.crop.preview_columns", previewColumns);
		drawPreviewLayoutControl(context, layout, layout.panelY + 144,
				"picturewall.crop.preview_rows", previewRows);
		if (previewTexture == null) {
			Text message = Text.translatable(PictureTextureCache.hasFailed(source)
					? "picturewall.crop.preview_failed" : "picturewall.crop.preview_loading");
			context.drawText(textRenderer, message,
					boxX + (boxWidth - textRenderer.getWidth(message)) / 2,
					boxY + boxHeight / 2 - 4, 0xFFE7EAF0, false);
			return;
		}

		double minU = crop.left() / 100.0;
		double minV = crop.top() / 100.0;
		double maxU = 1.0 - crop.right() / 100.0;
		double maxV = 1.0 - crop.bottom() / 100.0;
		double imageAspect = previewTexture.width() * (maxU - minU)
				/ (previewTexture.height() * (maxV - minV));
		double aspect = frameAspect();
		if (imageAspect > aspect) {
			double visibleWidth = (maxV - minV) * aspect * previewTexture.height() / previewTexture.width();
			minU += ((maxU - minU) - visibleWidth) / 2.0;
			maxU = minU + visibleWidth;
		} else if (imageAspect < aspect) {
			double visibleHeight = (maxU - minU) * previewTexture.width() / (aspect * previewTexture.height());
			minV += ((maxV - minV) - visibleHeight) / 2.0;
			maxV = minV + visibleHeight;
		}

		int innerWidth = boxWidth - 8;
		int innerHeight = boxHeight - 8;
		double scale = Math.min(innerWidth / aspect, innerHeight);
		int imageWidth = Math.max(1, (int) Math.round(scale * aspect));
		int imageHeight = Math.max(1, (int) Math.round(scale));
		int imageX = boxX + (boxWidth - imageWidth) / 2;
		int imageY = boxY + (boxHeight - imageHeight) / 2;
		int sourceX = clamp((int) Math.round(minU * previewTexture.width()), 0, previewTexture.width() - 1);
		int sourceY = clamp((int) Math.round(minV * previewTexture.height()), 0, previewTexture.height() - 1);
		int sourceWidth = clamp((int) Math.round((maxU - minU) * previewTexture.width()),
				1, previewTexture.width() - sourceX);
		int sourceHeight = clamp((int) Math.round((maxV - minV) * previewTexture.height()),
				1, previewTexture.height() - sourceY);
		context.drawTexture(previewTexture.id(), imageX, imageY, imageWidth, imageHeight,
				sourceX, sourceY, sourceWidth, sourceHeight,
				previewTexture.width(), previewTexture.height());

		overlayUnplacedCells(context, imageX, imageY, imageX + imageWidth, imageY + imageHeight);
		drawGridLines(context, imageX, imageY, imageX + imageWidth, imageY + imageHeight, 0xAAFFFFFF);
		context.drawBorder(imageX, imageY, imageWidth, imageHeight, 0xFF83B7FF);
	}

	private int previewFrameCount() {
		if (previewColumns == frameGroup.layout.width(frameGroup.facing)
				&& previewRows == frameGroup.layout.height()) {
			return frameGroup.layout.members().size();
		}
		return previewColumns * previewRows;
	}

	private void drawPreviewLayoutControl(DrawContext context, CropLayout layout, int y,
			String labelKey, int value) {
		context.drawText(textRenderer, Text.translatable(labelKey), layout.panelX + 12,
				y + 5, 0xFFD7DAE0, false);
		int right = layout.panelX + layout.panelWidth - 12;
		drawActionButton(context, right - 18, y, 18, 18, Text.literal("+"),
				-1, -1, false);
		context.drawText(textRenderer, Text.literal(Integer.toString(value)),
				right - 38 - textRenderer.getWidth(Integer.toString(value)) / 2,
				y + 5, 0xFFFFFFFF, false);
		drawActionButton(context, right - 68, y, 18, 18, Text.literal("-"),
				-1, -1, false);
	}

	private void drawHandle(DrawContext context, int x, int y) {
		int half = HANDLE_SIZE / 2;
		context.fill(x - half, y - half, x + half, y + half, 0xFFFFFFFF);
		context.drawBorder(x - half, y - half, HANDLE_SIZE, HANDLE_SIZE, 0xFF4A78B8);
	}

	private ImageCrop currentCropOrInitial() {
		ImageCrop crop = readCrop();
		return crop == null ? initialCrop : crop;
	}

	private void renderSlider(DrawContext context, CropLayout layout, String label,
			int row, int value) {
		int y = layout.panelY + settingsContentTop(layout) + row * SETTINGS_ROW_HEIGHT - settingsScroll;
		context.drawText(textRenderer, Text.translatable(label), layout.panelX + 12, y + 5,
				0xFFD7DAE0, false);
		context.drawText(textRenderer, Text.literal("%"), layout.fieldX + 46, y + 5,
				0xFF9DA4AF, false);
		int trackX = layout.panelX + 12;
		int trackY = y + 25;
		int trackWidth = layout.panelWidth - 24;
		fillRounded(context, trackX, trackY, trackWidth, 4, 0xFF31363F);
		int knobX = trackX + trackWidth * value / 99;
		fillRounded(context, trackX, trackY, (knobX - trackX) + 2, 4, 0xFF83B7FF);
		fillRounded(context, knobX - 4, trackY - 2, 8, 8, 0xFFEAF2FC);
		context.drawBorder(knobX - 4, trackY - 2, 8, 8, 0xFF83B7FF);
		context.fill(trackX, y + SETTINGS_ROW_CONTENT_HEIGHT, trackX + trackWidth,
				y + SETTINGS_ROW_CONTENT_HEIGHT + 1, 0xFF343A44);
	}

	private void drawActionButton(DrawContext context, int x, int y, int width, int height,
			Text label, int mouseX, int mouseY, boolean primary) {
		boolean hovered = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;
		int background = primary ? (hovered ? 0xFF4F83C5 : 0xFF3D73B6)
				: (hovered ? 0xFF464C56 : 0xFF383D45);
		fillRounded(context, x, y, width, height, background);
		context.drawBorder(x, y, width, height, primary ? 0xFF83B7FF : 0xFF626974);
		context.drawText(textRenderer, label,
				x + (width - textRenderer.getWidth(label)) / 2, y + 8,
				primary ? 0xFFFFFFFF : 0xFFE8EAF0, false);
	}

	@Override
	public void render(DrawContext context, int mouseX, int mouseY, float delta) {
		PictureTextureCache.Texture texture = PictureTextureCache.get(source);
		if (texture != null) {
			previewTexture = texture;
		}
		if (aspectLocked && previewTexture != null
				&& (aspectTextureWidth != previewTexture.width() || aspectTextureHeight != previewTexture.height())) {
			applyAspectLockToFields();
		}
		context.fill(0, 0, width, height, 0x990B0D12);
		CropLayout layout = layout();
		settingsScroll = clamp(settingsScroll, 0, maxSettingsScroll(layout));

		fillRounded(context, layout.cardX, layout.cardY, layout.cardWidth, layout.cardHeight, 0xFF171A20);
		context.drawBorder(layout.cardX, layout.cardY, layout.cardWidth, layout.cardHeight, 0xFF3E434C);
		context.fill(layout.cardX, layout.cardY, layout.cardX + layout.cardWidth,
				layout.cardY + HEADER_HEIGHT, 0xFF20242B);
		context.drawText(textRenderer, title, layout.cardX + 18, layout.cardY + 18, 0xFFFFFFFF, false);
		if (width >= 680) {
			context.drawText(textRenderer, Text.translatable("picturewall.crop.hint"),
					layout.cardX + 116, layout.cardY + 19, 0xFF9DA4AF, false);
		}

		renderPreview(context, layout.previewX, layout.previewY, layout.previewWidth,
				layout.previewHeight, currentCropOrInitial());

		fillRounded(context, layout.panelX, layout.panelY, layout.panelWidth,
				layout.previewHeight, 0xFF20242B);
		context.drawBorder(layout.panelX, layout.panelY, layout.panelWidth,
				layout.previewHeight, 0xFF3E434C);
		context.drawText(textRenderer, Text.translatable("picturewall.crop.panel_title"),
				layout.panelX + 16, layout.panelY + 12, 0xFFFFFFFF, false);
		if (showsGroupPreview(layout)) {
			renderGroupPreview(context, layout, currentCropOrInitial());
		}
		drawActionButton(context, layout.panelX + 12, aspectButtonY(layout),
				layout.panelWidth - 24, 22,
				Text.translatable(aspectLocked ? "picturewall.crop.aspect_locked" : "picturewall.crop.aspect_lock"),
				mouseX, mouseY, aspectLocked);

		ImageCrop crop = currentCropOrInitial();
		int contentTop = layout.panelY + settingsContentTop(layout) - 8;
		int contentBottom = layout.panelY + layout.previewHeight - 8;
		context.enableScissor(layout.panelX + 6, contentTop, layout.panelX + layout.panelWidth - 8,
				contentBottom);
		renderSlider(context, layout, "picturewall.crop.left", 0, crop.left());
		renderSlider(context, layout, "picturewall.crop.top", 1, crop.top());
		renderSlider(context, layout, "picturewall.crop.right", 2, crop.right());
		renderSlider(context, layout, "picturewall.crop.bottom", 3, crop.bottom());
		updateFieldPositions(layout);
		leftField.render(context, mouseX, mouseY, delta);
		topField.render(context, mouseX, mouseY, delta);
		rightField.render(context, mouseX, mouseY, delta);
		bottomField.render(context, mouseX, mouseY, delta);
		context.disableScissor();

		int scrollTrackHeight = Math.max(1, contentBottom - contentTop);
		int contentHeight = settingsContentBottom(layout) - (settingsContentTop(layout) - 8);
		int thumbHeight = Math.max(12, scrollTrackHeight * scrollTrackHeight / Math.max(scrollTrackHeight, contentHeight));
		int thumbTravel = scrollTrackHeight - thumbHeight;
		int maxScroll = maxSettingsScroll(layout);
		int thumbY = contentTop + (maxScroll == 0 ? 0 : thumbTravel * settingsScroll / maxScroll);
		context.fill(layout.panelX + layout.panelWidth - 5, contentTop,
				layout.panelX + layout.panelWidth - 3, contentBottom, 0xFF303640);
		context.fill(layout.panelX + layout.panelWidth - 5, thumbY,
				layout.panelX + layout.panelWidth - 3, thumbY + thumbHeight, 0xFF83B7FF);

		context.fill(layout.cardX, layout.cardY + layout.cardHeight - FOOTER_HEIGHT,
				layout.cardX + layout.cardWidth,
				layout.cardY + layout.cardHeight, 0xFF20242B);

		int buttonWidth = 104;
		int footerY = layout.footerY;
		int rightEdge = layout.cardX + layout.cardWidth - 18;
		drawActionButton(context, rightEdge - buttonWidth * 3 - 16, footerY,
				buttonWidth, 28, Text.translatable("picturewall.crop.reset"), mouseX, mouseY, false);
		drawActionButton(context, rightEdge - buttonWidth * 2 - 8, footerY,
				buttonWidth, 28, Text.literal(Text.translatable("gui.cancel").getString()),
				mouseX, mouseY, false);
		drawActionButton(context, rightEdge - buttonWidth, footerY,
				buttonWidth, 28, Text.translatable("gui.done"), mouseX, mouseY, true);

		if (!error.isEmpty()) {
			context.drawText(textRenderer, error, (width - textRenderer.getWidth(error)) / 2,
					layout.footerY - 12, 0xFFFF7777, false);
		}
	}

	@Override
	public boolean mouseClicked(double mouseX, double mouseY, int button) {
		CropLayout layout = layout();
		int rightEdge = layout.cardX + layout.cardWidth - 18;
		int buttonWidth = 104;
		int footerY = layout.footerY;
		if (button == 0) {
			if (showsGroupPreview(layout)) {
				int columnsY = layout.panelY + 122;
				int rowsY = layout.panelY + 144;
				if ((mouseY >= columnsY && mouseY <= columnsY + 18)
						|| (mouseY >= rowsY && mouseY <= rowsY + 18)) {
					int right = layout.panelX + layout.panelWidth - 12;
					int controlY = mouseY <= columnsY + 18 ? columnsY : rowsY;
					boolean columns = controlY == columnsY;
					if (mouseX >= right - 68 && mouseX <= right - 50) {
						adjustPreviewLayout(columns, -1);
						return true;
					}
					if (mouseX >= right - 18 && mouseX <= right) {
						adjustPreviewLayout(columns, 1);
						return true;
					}
				}
			}
			int aspectButtonX = layout.panelX + 12;
			int lockButtonY = aspectButtonY(layout);
			if (mouseX >= aspectButtonX && mouseX <= aspectButtonX + layout.panelWidth - 24
					&& mouseY >= lockButtonY && mouseY <= lockButtonY + 22) {
				toggleAspectLock();
				return true;
			}
			if (mouseX >= rightEdge - buttonWidth * 3 - 16 && mouseX <= rightEdge - buttonWidth * 2 - 16
					&& mouseY >= footerY && mouseY <= footerY + 28) {
				reset();
				return true;
			}
			if (mouseX >= rightEdge - buttonWidth * 2 - 8 && mouseX <= rightEdge - buttonWidth - 8
					&& mouseY >= footerY && mouseY <= footerY + 28) {
				MinecraftClient.getInstance().setScreen(parent);
				return true;
			}
			if (mouseX >= rightEdge - buttonWidth && mouseX <= rightEdge
					&& mouseY >= footerY && mouseY <= footerY + 28) {
				apply();
				return true;
			}
		}

		if (button == 0) {
			sliderSide = pickSlider(layout, mouseX, mouseY);
			if (sliderSide != CropSide.NONE) {
				updateSlider(mouseX);
				return true;
			}
		}

		if (button == 0 && previewTexture != null
				&& mouseX >= imageX && mouseX <= imageX + imageWidth
				&& mouseY >= imageY && mouseY <= imageY + imageHeight) {
			ImageCrop crop = currentCropOrInitial();
			int left = imageX + imageWidth * crop.left() / 100;
			int top = imageY + imageHeight * crop.top() / 100;
			int right = imageX + imageWidth * (100 - crop.right()) / 100;
			int bottom = imageY + imageHeight * (100 - crop.bottom()) / 100;
			dragMode = pickDragMode(mouseX, mouseY, left, top, right, bottom);
			dragStartCrop = crop;
			dragStartX = mouseX;
			dragStartY = mouseY;
			return true;
		}
		return super.mouseClicked(mouseX, mouseY, button);
	}

	private CropSide pickSlider(CropLayout layout, double mouseX, double mouseY) {
		int trackX = layout.panelX + 12;
		int trackWidth = layout.panelWidth - 24;
		int contentTop = layout.panelY + settingsContentTop(layout) - 8;
		int contentBottom = layout.panelY + layout.previewHeight - 8;
		for (int row = 0; row < 4; row++) {
			int trackY = layout.panelY + settingsContentTop(layout) + row * SETTINGS_ROW_HEIGHT
					- settingsScroll + 25;
			if (mouseX >= trackX - 4 && mouseX <= trackX + trackWidth + 4
					&& mouseY >= trackY - 4 && mouseY <= trackY + 6
					&& mouseY >= contentTop && mouseY <= contentBottom) {
				return CropSide.values()[row + 1];
			}
		}
		return CropSide.NONE;
	}

	private void updateSlider(double mouseX) {
		CropLayout layout = layout();
		int trackX = layout.panelX + 12;
		int trackWidth = layout.panelWidth - 24;
		int value = (int) Math.round((mouseX - trackX) * 99 / (double) trackWidth);
		value = clamp(value, 0, 99);
		ImageCrop crop = currentCropOrInitial();
		ImageCrop updated = switch (sliderSide) {
			case LEFT -> new ImageCrop(clamp(value, 0, 99 - crop.right()), crop.top(), crop.right(), crop.bottom());
			case TOP -> new ImageCrop(crop.left(), clamp(value, 0, 99 - crop.bottom()), crop.right(), crop.bottom());
			case RIGHT -> new ImageCrop(crop.left(), crop.top(), clamp(value, 0, 99 - crop.left()), crop.bottom());
			case BOTTOM -> new ImageCrop(crop.left(), crop.top(), crop.right(), clamp(value, 0, 99 - crop.top()));
			default -> crop;
		};
		if (updated.isValid()) {
			if (aspectLocked) {
				updated = fitToFrameAspect(updated);
			}
			setFields(updated);
			error = "";
		}
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
		CropLayout layout = layout();
		if (mouseX >= layout.panelX && mouseX <= layout.panelX + layout.panelWidth
				&& mouseY >= layout.panelY && mouseY <= layout.panelY + layout.previewHeight) {
			settingsScroll = clamp(settingsScroll - (int) Math.round(verticalAmount * 18),
					0, maxSettingsScroll(layout));
			updateFieldPositions(layout);
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
	}

	private DragMode pickDragMode(double x, double y, int left, int top, int right, int bottom) {
		boolean nearLeft = Math.abs(x - left) <= EDGE_HIT_DISTANCE;
		boolean nearRight = Math.abs(x - right) <= EDGE_HIT_DISTANCE;
		boolean nearTop = Math.abs(y - top) <= EDGE_HIT_DISTANCE;
		boolean nearBottom = Math.abs(y - bottom) <= EDGE_HIT_DISTANCE;
		if (nearLeft && nearTop) return DragMode.TOP_LEFT;
		if (nearRight && nearTop) return DragMode.TOP_RIGHT;
		if (nearLeft && nearBottom) return DragMode.BOTTOM_LEFT;
		if (nearRight && nearBottom) return DragMode.BOTTOM_RIGHT;
		if (nearLeft) return DragMode.LEFT;
		if (nearRight) return DragMode.RIGHT;
		if (nearTop) return DragMode.TOP;
		if (nearBottom) return DragMode.BOTTOM;
		if (x > left && x < right && y > top && y < bottom) return DragMode.MOVE;

		double[] distances = {Math.abs(x - left), Math.abs(y - top),
				Math.abs(x - right), Math.abs(y - bottom)};
		int closest = 0;
		for (int i = 1; i < distances.length; i++) {
			if (distances[i] < distances[closest]) closest = i;
		}
		return switch (closest) {
			case 0 -> DragMode.LEFT;
			case 1 -> DragMode.TOP;
			case 2 -> DragMode.RIGHT;
			default -> DragMode.BOTTOM;
		};
	}

	@Override
	public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
		if (sliderSide != CropSide.NONE && button == 0) {
			updateSlider(mouseX);
			return true;
		}
		if (dragMode == DragMode.NONE || button != 0 || dragStartCrop == null) {
			return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
		}
		ImageCrop crop = draggedCrop(mouseX, mouseY);
		if (crop != null) {
			setFields(crop);
			error = "";
		}
		return true;
	}

	private ImageCrop draggedCrop(double mouseX, double mouseY) {
		int left = dragStartCrop.left();
		int top = dragStartCrop.top();
		int right = dragStartCrop.right();
		int bottom = dragStartCrop.bottom();
		int dx = (int) Math.round((mouseX - dragStartX) * 100 / imageWidth);
		int dy = (int) Math.round((mouseY - dragStartY) * 100 / imageHeight);
		switch (dragMode) {
			case LEFT, TOP_LEFT, BOTTOM_LEFT -> left = clamp(left + dx, 0, 99 - right);
			case RIGHT, TOP_RIGHT, BOTTOM_RIGHT -> right = clamp(right - dx, 0, 99 - left);
			default -> {
			}
		}
		switch (dragMode) {
			case TOP, TOP_LEFT, TOP_RIGHT -> top = clamp(top + dy, 0, 99 - bottom);
			case BOTTOM, BOTTOM_LEFT, BOTTOM_RIGHT -> bottom = clamp(bottom - dy, 0, 99 - top);
			default -> {
			}
		}
		if (dragMode == DragMode.MOVE) {
			int horizontalDelta = clamp(dx, -left, right);
			left += horizontalDelta;
			right -= horizontalDelta;
			int verticalDelta = clamp(dy, -top, bottom);
			top += verticalDelta;
			bottom -= verticalDelta;
		}
		ImageCrop crop = new ImageCrop(left, top, right, bottom);
		return aspectLocked && dragMode != DragMode.MOVE ? fitToFrameAspect(crop) : crop;
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	@Override
	public boolean mouseReleased(double mouseX, double mouseY, int button) {
		if (button == 0 && (dragMode != DragMode.NONE || sliderSide != CropSide.NONE)) {
			dragMode = DragMode.NONE;
			sliderSide = CropSide.NONE;
			dragStartCrop = null;
			return true;
		}
		return super.mouseReleased(mouseX, mouseY, button);
	}

	private enum DragMode {
		NONE, LEFT, TOP, RIGHT, BOTTOM, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, MOVE
	}

	private enum CropSide {
		NONE, LEFT, TOP, RIGHT, BOTTOM
	}

	private record FrameGroup(ConnectedFrameLayouts.Layout layout, Direction facing) {
	}

	private record CropLayout(int cardX, int cardY, int cardWidth, int cardHeight,
			int previewX, int previewY, int previewWidth, int previewHeight,
			int panelX, int panelY, int panelWidth, int fieldX, int footerY) {
	}
}
