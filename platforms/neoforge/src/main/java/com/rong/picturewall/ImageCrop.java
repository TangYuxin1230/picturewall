package com.rong.picturewall;

public record ImageCrop(int left, int top, int right, int bottom) {
   public static final ImageCrop NONE = new ImageCrop(0, 0, 0, 0);

   public boolean isValid() {
      return this.left >= 0
         && this.top >= 0
         && this.right >= 0
         && this.bottom >= 0
         && this.left < 100
         && this.right < 100
         && this.top < 100
         && this.bottom < 100
         && this.left + this.right < 100
         && this.top + this.bottom < 100;
   }
}
