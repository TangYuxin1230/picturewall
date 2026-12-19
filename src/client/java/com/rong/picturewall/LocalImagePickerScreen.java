package com.rong.picturewall;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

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
	private TextFieldWidget directoryField;
	private List<Path> entries = List.of();
	private String status = "";

	public LocalImagePickerScreen(ImageSourceScreen editor, Path directory) {
		this(editor, directory, 0);
	}

	private LocalImagePickerScreen(ImageSourceScreen editor, Path directory, int page) {
		super(Text.translatable("picturewall.picker.title"));
		this.editor = editor;
		this.directory = directory.toAbsolutePath().normalize();
		this.page = page;
	}

	@Override
	protected void init() {
		PickerLayout layout = layout();
		directoryField = new TextFieldWidget(textRenderer, layout.pathX, layout.pathY + 4,
				layout.pathFieldWidth, 20, Text.empty());
		directoryField.setMaxLength(4096);
		directoryField.setText(directory.toString());
		addDrawableChild(directoryField);
		loadEntries();
	}

	private PickerLayout layout() {
		int cardX = CARD_MARGIN;
		int cardY = 12;
		int cardWidth = Math.max(1, width - CARD_MARGIN * 2);
		int cardHeight = Math.max(1, height - cardY * 2);
		int pathX = cardX + 16;
		int pathY = cardY + HEADER_HEIGHT + 6;
		int pathFieldWidth = Math.max(48, cardWidth - 32 - 56 - 54 - 16);
		int openX = pathX + pathFieldWidth + 6;
		int upX = openX + 56 + 8;
		int footerY = cardY + cardHeight - FOOTER_HEIGHT + 4;
		int listTop = pathY + 28 + (status.isEmpty() ? 8 : 20);
		int listBottom = footerY - 8;
		int listHeight = Math.max(1, listBottom - listTop);
		int pageSize = Math.max(1, Math.min(MAX_PAGE_SIZE,
				(listHeight + ROW_GAP) / (MIN_ROW_HEIGHT + ROW_GAP)));
		int rowHeight = Math.max(1, (listHeight - ROW_GAP * (pageSize - 1)) / pageSize);
		int buttonGroupWidth = 72 + 8 + 72 + 8 + 82;
		int buttonsX = cardX + cardWidth - 16 - buttonGroupWidth;
		return new PickerLayout(cardX, cardY, cardWidth, cardHeight, pathX, pathY,
				pathFieldWidth, openX, upX, listTop, listBottom, pageSize, rowHeight,
				footerY, buttonsX);
	}

	private int pageCount(PickerLayout layout) {
		return Math.max(1, (entries.size() + layout.pageSize - 1) / layout.pageSize);
	}

	private void loadEntries() {
		try (Stream<Path> children = Files.list(directory)) {
			entries = children
					.filter(path -> Files.isDirectory(path) || isSupportedMedia(path))
					.limit(MAX_ENTRIES + 1L)
					.sorted(Comparator.<Path, Boolean>comparing(path -> !Files.isDirectory(path))
							.thenComparing(path -> path.getFileName().toString(), String.CASE_INSENSITIVE_ORDER))
					.toList();
			if (entries.size() > MAX_ENTRIES) {
				entries = entries.subList(0, MAX_ENTRIES);
				status = Text.translatable("picturewall.picker.too_many").getString();
			}
			if (entries.isEmpty() && status.isEmpty()) {
				status = Text.translatable("picturewall.picker.empty").getString();
			}
		} catch (IOException | SecurityException exception) {
			entries = List.of();
			status = Text.translatable("picturewall.picker.unreadable").getString();
			PictureWallMod.LOGGER.warn("Could not list images in directory {}", directory, exception);
		}
	}

	private static boolean isSupportedMedia(Path path) {
		String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
		return name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg")
				|| name.endsWith(".gif") || name.endsWith(".bmp") || name.endsWith(".tif")
				|| name.endsWith(".tiff") || name.endsWith(".wbmp") || name.endsWith(".mp4");
	}

	private void select(Path entry, boolean isDirectory) {
		if (isDirectory) {
			MinecraftClient.getInstance().setScreen(new LocalImagePickerScreen(editor, entry));
			return;
		}
		editor.importImage(entry);
		returnToEditor();
	}

	private void openEnteredDirectory() {
		try {
			Path entered = Path.of(directoryField.getText()).toAbsolutePath().normalize();
			if (!Files.isDirectory(entered)) {
				status = Text.translatable("picturewall.picker.not_directory").getString();
				return;
			}
			MinecraftClient.getInstance().setScreen(new LocalImagePickerScreen(editor, entered));
		} catch (InvalidPathException | SecurityException exception) {
			status = Text.translatable("picturewall.picker.invalid_path").getString();
		}
	}

	private void goToParent() {
		Path parent = directory.getParent();
		if (parent != null) {
			MinecraftClient.getInstance().setScreen(new LocalImagePickerScreen(editor, parent));
		}
	}

	private void changePage(int newPage) {
		MinecraftClient.getInstance().setScreen(new LocalImagePickerScreen(editor, directory, newPage));
	}

	private void returnToEditor() {
		MinecraftClient.getInstance().setScreen(editor);
	}

	private void fillRounded(DrawContext context, int x, int y, int width, int height, int color) {
		context.fill(x + 1, y, x + width - 1, y + height, color);
		context.fill(x, y + 1, x + width, y + height - 1, color);
	}

	private void drawButton(DrawContext context, int x, int y, int buttonWidth, int buttonHeight,
			Text label, int mouseX, int mouseY, boolean primary, boolean enabled) {
		boolean hovered = enabled && mouseX >= x && mouseX <= x + buttonWidth
				&& mouseY >= y && mouseY <= y + buttonHeight;
		int background = !enabled ? 0xFF282C33
				: primary ? (hovered ? 0xFF4F83C5 : 0xFF3D73B6)
						: (hovered ? 0xFF464C56 : 0xFF383D45);
		int border = !enabled ? 0xFF343941 : primary ? 0xFF83B7FF : 0xFF626974;
		fillRounded(context, x, y, buttonWidth, buttonHeight, background);
		context.drawBorder(x, y, buttonWidth, buttonHeight, border);
		int textColor = enabled ? 0xFFE8EAF0 : 0xFF777D87;
		context.drawText(textRenderer, label,
				x + (buttonWidth - textRenderer.getWidth(label)) / 2,
				y + (buttonHeight - 9) / 2, textColor, false);
	}

	private void drawEntry(DrawContext context, PickerLayout layout, Path entry, int row,
			int mouseX, int mouseY) {
		int x = layout.cardX + 16;
		int y = layout.listTop + row * (layout.rowHeight + ROW_GAP);
		int rowWidth = layout.cardWidth - 32;
		boolean hovered = mouseX >= x && mouseX <= x + rowWidth
				&& mouseY >= y && mouseY <= y + layout.rowHeight;
		boolean isDirectory = Files.isDirectory(entry);
		String name = entry.getFileName().toString();
		String extension = name.toLowerCase(Locale.ROOT);
		String badge = isDirectory ? "DIR" : extension.endsWith(".mp4") ? "MP4" : "IMG";
		int badgeColor = isDirectory ? 0xFF41698F
				: badge.equals("MP4") ? 0xFF6D538B : 0xFF3D725D;

		fillRounded(context, x, y, rowWidth, layout.rowHeight,
				hovered ? 0xFF303640 : 0xFF24282F);
		context.drawBorder(x, y, rowWidth, layout.rowHeight,
				hovered ? 0xFF83B7FF : 0xFF373D47);
		fillRounded(context, x + 10, y + (layout.rowHeight - 16) / 2, 38, 16, badgeColor);
		context.drawText(textRenderer, Text.literal(badge),
				x + 10 + (38 - textRenderer.getWidth(badge)) / 2,
				y + (layout.rowHeight - 9) / 2, 0xFFFFFFFF, false);
		String label = textRenderer.trimToWidth(name, Math.max(12, rowWidth - 78));
		context.drawText(textRenderer, Text.literal(label), x + 58,
				y + (layout.rowHeight - 9) / 2, 0xFFE6E9EF, false);
		context.drawText(textRenderer, Text.literal(isDirectory ? ">" : "+"),
				x + rowWidth - 16, y + (layout.rowHeight - 9) / 2,
				hovered ? 0xFF83B7FF : 0xFF89919D, false);
	}

	@Override
	public boolean mouseClicked(double mouseX, double mouseY, int button) {
		if (button != 0) {
			return super.mouseClicked(mouseX, mouseY, button);
		}

		PickerLayout layout = layout();
		int buttonY = layout.footerY;
		int previousX = layout.buttonsX;
		int nextX = previousX + 80;
		int doneX = nextX + 80;
		int currentPage = Math.min(page, pageCount(layout) - 1);
		if (mouseY >= layout.pathY && mouseY <= layout.pathY + 28) {
			if (mouseX >= layout.openX && mouseX <= layout.openX + 56) {
				openEnteredDirectory();
				return true;
			}
			if (mouseX >= layout.upX && mouseX <= layout.upX + 54) {
				goToParent();
				return true;
			}
		}

		if (mouseY >= layout.listTop && mouseY <= layout.listBottom) {
			int rowStep = layout.rowHeight + ROW_GAP;
			int row = (int) (mouseY - layout.listTop) / rowStep;
			int rowOffset = (int) (mouseY - layout.listTop) % rowStep;
			int entryIndex = currentPage * layout.pageSize + row;
			if (rowOffset < layout.rowHeight && row < layout.pageSize && entryIndex < entries.size()) {
				Path entry = entries.get(entryIndex);
				select(entry, Files.isDirectory(entry));
				return true;
			}
		}

		if (mouseY >= buttonY && mouseY <= buttonY + 24) {
			if (mouseX >= previousX && mouseX <= previousX + 72) {
				if (currentPage > 0) changePage(currentPage - 1);
				return true;
			}
			if (mouseX >= nextX && mouseX <= nextX + 72) {
				if (currentPage + 1 < pageCount(layout)) changePage(currentPage + 1);
				return true;
			}
			if (mouseX >= doneX && mouseX <= doneX + 82) {
				returnToEditor();
				return true;
			}
		}
		return super.mouseClicked(mouseX, mouseY, button);
	}

	@Override
	public void render(DrawContext context, int mouseX, int mouseY, float delta) {
		context.fill(0, 0, width, height, 0x990B0D12);
		PickerLayout layout = layout();
		fillRounded(context, layout.cardX, layout.cardY, layout.cardWidth, layout.cardHeight, 0xFF171A20);
		context.drawBorder(layout.cardX, layout.cardY, layout.cardWidth, layout.cardHeight, 0xFF3E434C);
		context.fill(layout.cardX, layout.cardY, layout.cardX + layout.cardWidth,
				layout.cardY + HEADER_HEIGHT, 0xFF20242B);
		context.drawText(textRenderer, title, layout.cardX + 16, layout.cardY + 13, 0xFFFFFFFF, false);

		fillRounded(context, layout.pathX - 2, layout.pathY, layout.cardWidth - 28, 28, 0xFF24282F);
		context.drawBorder(layout.pathX - 2, layout.pathY, layout.cardWidth - 28, 28, 0xFF373D47);
		drawButton(context, layout.openX, layout.pathY + 3, 56, 22,
				Text.translatable("picturewall.picker.open"), mouseX, mouseY, true, true);
		drawButton(context, layout.upX, layout.pathY + 3, 54, 22,
				Text.translatable("picturewall.picker.up"), mouseX, mouseY, false, directory.getParent() != null);

		if (!status.isEmpty()) {
			String visibleStatus = textRenderer.trimToWidth(status, layout.cardWidth - 32);
			context.drawText(textRenderer, Text.literal(visibleStatus),
					layout.cardX + 16, layout.listTop - 13, 0xFFFFC46B, false);
		}

		int currentPage = Math.min(page, pageCount(layout) - 1);
		int first = currentPage * layout.pageSize;
		int visibleEntries = Math.min(layout.pageSize, Math.max(0, entries.size() - first));
		if (visibleEntries == 0) {
			Text empty = Text.translatable("picturewall.picker.empty");
			context.drawText(textRenderer, empty,
					layout.cardX + (layout.cardWidth - textRenderer.getWidth(empty)) / 2,
					layout.listTop + Math.max(0, (layout.listBottom - layout.listTop) / 2 - 4),
					0xFF9DA4AF, false);
		} else {
			for (int row = 0; row < visibleEntries; row++) {
				drawEntry(context, layout, entries.get(first + row), row, mouseX, mouseY);
			}
		}

		int pageCount = pageCount(layout);
		int previousX = layout.buttonsX;
		int nextX = previousX + 80;
		int doneX = nextX + 80;
		context.drawText(textRenderer, Text.literal((currentPage + 1) + " / " + pageCount),
				layout.cardX + 16, layout.footerY + 8, 0xFFB8C0CC, false);
		drawButton(context, previousX, layout.footerY, 72, 24,
				Text.translatable("picturewall.picker.previous"), mouseX, mouseY, false, currentPage > 0);
		drawButton(context, nextX, layout.footerY, 72, 24,
				Text.translatable("picturewall.picker.next"), mouseX, mouseY, false,
				currentPage + 1 < pageCount);
		drawButton(context, doneX, layout.footerY, 82, 24,
				Text.translatable("gui.done"), mouseX, mouseY, true, true);

		directoryField.render(context, mouseX, mouseY, delta);
	}

	private record PickerLayout(int cardX, int cardY, int cardWidth, int cardHeight,
			int pathX, int pathY, int pathFieldWidth, int openX, int upX,
			int listTop, int listBottom, int pageSize, int rowHeight, int footerY, int buttonsX) {
	}
}
