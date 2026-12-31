package com.rong.picturewall;

import java.net.URI;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup.Provider;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

public class PictureFrameBlockEntity extends BlockEntity {
   private static final Set<PictureFrameBlockEntity> LOADED_FRAMES = ConcurrentHashMap.newKeySet();
   private String source = "";
   private ImageCrop crop = ImageCrop.NONE;
   private String linkGroup = "";

   public PictureFrameBlockEntity(BlockPos pos, BlockState state) {
      super(PictureWallMod.PICTURE_FRAME_ENTITY.get(), pos, state);
      LOADED_FRAMES.add(this);
   }

   public static Collection<PictureFrameBlockEntity> loadedFrames() {
      return LOADED_FRAMES;
   }

   @Override
   public void setRemoved() {
      LOADED_FRAMES.remove(this);
      super.setRemoved();
   }

   public String getSource() {
      return this.source;
   }

   public ImageCrop getCrop() {
      return this.crop;
   }

   public String getLinkGroup() {
      return this.linkGroup;
   }

   public void setImage(String source, ImageCrop crop) {
      this.source = source;
      this.crop = crop;
      this.markAndSync();
   }

   public void setLinkGroup(String linkGroup) {
      this.linkGroup = isValidLinkGroup(linkGroup) ? linkGroup : "";
      this.markAndSync();
   }

   private void markAndSync() {
      this.setChanged();
      if (this.level != null) {
         this.level.sendBlockUpdated(this.worldPosition, this.getBlockState(), this.getBlockState(), 3);
      }
   }

   private static boolean isValidLinkGroup(String linkGroup) {
      if (linkGroup != null && !linkGroup.isEmpty()) {
         try {
            UUID.fromString(linkGroup);
            return true;
         } catch (IllegalArgumentException var2) {
            return false;
         }
      } else {
         return false;
      }
   }

   public static boolean isValidSource(String source) {
      if (source == null || source.isBlank() || source.length() > 2048) {
         return false;
      } else if (source.startsWith("local:")) {
         String filename = source.substring("local:".length());
         return filename.matches("[a-zA-Z0-9._-]{1,128}") && !filename.equals(".") && !filename.equals("..");
      } else {
         try {
            URI uri = URI.create(source);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
               && uri.getHost() != null
               && uri.getUserInfo() == null;
         } catch (IllegalArgumentException var2) {
            return false;
         }
      }
   }

   protected void saveAdditional(CompoundTag nbt, Provider registries) {
      super.saveAdditional(nbt, registries);
      nbt.putString("ImageSource", this.source);
      nbt.putInt("ImageCropLeft", this.crop.left());
      nbt.putInt("ImageCropTop", this.crop.top());
      nbt.putInt("ImageCropRight", this.crop.right());
      nbt.putInt("ImageCropBottom", this.crop.bottom());
      nbt.putString("LinkGroup", this.linkGroup);
   }

   protected void loadAdditional(CompoundTag nbt, Provider registries) {
      super.loadAdditional(nbt, registries);
      String saved = nbt.getString("ImageSource");
      this.source = isValidSource(saved) ? saved : "";
      ImageCrop savedCrop = new ImageCrop(nbt.getInt("ImageCropLeft"), nbt.getInt("ImageCropTop"), nbt.getInt("ImageCropRight"), nbt.getInt("ImageCropBottom"));
      this.crop = savedCrop.isValid() ? savedCrop : ImageCrop.NONE;
      String savedLinkGroup = nbt.getString("LinkGroup");
      this.linkGroup = isValidLinkGroup(savedLinkGroup) ? savedLinkGroup : "";
   }

   public CompoundTag getUpdateTag(Provider registries) {
      return this.saveWithoutMetadata(registries);
   }

   @Nullable
   public ClientboundBlockEntityDataPacket toUpdatePacket() {
      return ClientboundBlockEntityDataPacket.create(this);
   }
}
