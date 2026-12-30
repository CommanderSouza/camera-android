/*
 * From Open Camera's JavaImageFunctionsHDR.java, copyright Mark Harman, https://opencamera.org.uk/
 * (commit f8e19e4 of https://git.code.sf.net/p/opencamera/code), GPL-3.0-or-later.
 * What Camera does not use is taken out: other tone mappings, HDR from other than 3 pictures, a dynamic range from one.
 */
package local.camera.merge;

import android.graphics.Bitmap;

class JavaImageFunctionsHDR {
    static class CreateMTBApplyFunction implements JavaImageProcessing.ApplyFunctionInterface {
        private final boolean use_mtb;
        private final int median_value;

        CreateMTBApplyFunction(boolean use_mtb, int median_value) {
            this.use_mtb = use_mtb;
            this.median_value = median_value;
        }

        @Override
        public void init(int n_threads) {
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int off_x, int off_y, int this_width, int this_height) {
            // unused
            throw new RuntimeException("not implemented");
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int [] pixels, int off_x, int off_y, int this_width, int this_height) {
            int [] pixels_out = output.getCachedPixelsI();
            if( use_mtb ) {
                for(int y=off_y,c=0;y<off_y+this_height;y++) {
                    for(int x=off_x;x<off_x+this_width;x++,c++) {
                        // this code is performance critical; note it's faster to avoid calls to Color.red/green/blue()
                        int color = pixels[c];
                        int r = (color >> 16) & 0xFF;
                        int g = (color >> 8) & 0xFF;
                        int b = color & 0xFF;

                        int value = Math.max(r, g);
                        value = Math.max(value, b);

                        // ignore small differences to reduce effect of noise - this helps testHDR22
                        int diff;
                        if( value > median_value )
                            diff = value - median_value;
                        else
                            diff = median_value - value;

                        if( diff <= 4 ) // should be same value as min_diff_c in HDRProcessor.autoAlignment()
                            pixels_out[c] = 127 << 24;
                        else if( value <= median_value )
                            pixels_out[c] = 0;
                        else
                            pixels_out[c] = 255 << 24;
                    }
                }
            }
            else {
                for(int y=off_y,c=0;y<off_y+this_height;y++) {
                    for(int x=off_x;x<off_x+this_width;x++,c++) {
                        // this code is performance critical; note it's faster to avoid calls to Color.red/green/blue()
                        int color = pixels[c];
                        int r = (color >> 16) & 0xFF;
                        int g = (color >> 8) & 0xFF;
                        int b = color & 0xFF;

                        int value = Math.max(r, g);
                        value = Math.max(value, b);

                        pixels_out[c] = value << 24;
                    }
                }
            }
        }
    }

    static class AlignMTBApplyFunction implements JavaImageProcessing.ApplyFunctionInterface {
        private int [][] errors = null;
        private final boolean use_mtb;
        private final Bitmap bitmap0;
        private JavaImageProcessing.FastAccessBitmap [] fast_bitmap0;
        private final Bitmap bitmap1;
        private JavaImageProcessing.FastAccessBitmap [] fast_bitmap1;
        private final int offset_x, offset_y;
        private final int step_size;

        AlignMTBApplyFunction(boolean use_mtb, Bitmap bitmap0, Bitmap bitmap1, int offset_x, int offset_y, int step_size) {
            this.use_mtb = use_mtb;
            this.bitmap0 = bitmap0;
            this.bitmap1 = bitmap1;
            this.offset_x = offset_x;
            this.offset_y = offset_y;
            this.step_size = step_size;
        }

        @Override
        public void init(int n_threads) {
            errors = new int[n_threads][];
            fast_bitmap0 = new JavaImageProcessing.FastAccessBitmap[n_threads];
            fast_bitmap1 = new JavaImageProcessing.FastAccessBitmap[n_threads];
            for(int i=0;i<n_threads;i++) {
                fast_bitmap0[i] = new JavaImageProcessing.FastAccessBitmap(bitmap0);
                fast_bitmap1[i] = new JavaImageProcessing.FastAccessBitmap(bitmap1);
            }
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int off_x, int off_y, int this_width, int this_height) {
            if( errors[thread_index] == null )
                errors[thread_index] = new int[9];

            /* We want to sample every step_size'th pixel. Because this is awkward to set up (and wasn't possible
               in renderscript version), instead we fake it by sampling over an input bitmap of size
               (width/step_size, height/step_size), and then scaling the coordinates by step_size.

               The reason we want to sample every step_size'th pixel is it's good enough for the algorithm to work,
               and is much faster.
               */
            int bitmap0_width = bitmap0.getWidth();
            int bitmap1_width = bitmap1.getWidth();
            int bitmap1_height = bitmap1.getHeight();
            if( use_mtb ) {
                int sy = off_y, ey = off_y+this_height;
                while( sy*step_size+offset_y < step_size )
                    sy++;
                while( (ey-1)*step_size+offset_y >= bitmap1_height-step_size )
                    ey--;
                for(int cy=sy;cy<ey;cy++) {
                    int y = cy*step_size;
                    int y_plus_offset = y+offset_y;

                    fast_bitmap0[thread_index].getPixel(0, y); // force cache to cover rows needed by this row
                    int bitmap0_cache_y = fast_bitmap0[thread_index].getCacheY();
                    int y_rel_bitmap0_cache = y-bitmap0_cache_y;
                    int [] bitmap0_cache_pixels = fast_bitmap0[thread_index].getCachedPixelsI();

                    fast_bitmap1[thread_index].ensureCache(y_plus_offset-step_size, y_plus_offset+step_size); // force cache to cover rows needed by this row
                    int bitmap1_cache_y = fast_bitmap1[thread_index].getCacheY();
                    int y_rel_bitmap1_cache = y-bitmap1_cache_y;
                    int [] bitmap1_cache_pixels = fast_bitmap1[thread_index].getCachedPixelsI();
                    int y_rel_bitmap1_cache_plus_offset = y_rel_bitmap1_cache+offset_y;

                    int sx = off_x, ex = off_x+this_width;
                    while( sx*step_size+offset_x < step_size )
                        sx++;
                    while( (ex-1)*step_size+offset_x >= bitmap1_width-step_size )
                        ex--;
                    for(int cx=sx;cx<ex;cx++) {
                        int x = cx*step_size;
                        int x_plus_offset = x+offset_x;
                        {
                            int pixel0 = bitmap0_cache_pixels[y_rel_bitmap0_cache*bitmap0_width+x] >>> 24;

                            // unroll loops
                            // check against 127 to ignore noise - see CreateMTBApplyFunction
                            int pixel1;

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset-step_size)*bitmap1_width+(x_plus_offset-step_size)] >>> 24;
                            if( pixel0 != pixel1 && pixel0 != 127 && pixel1 != 127 ) {
                                errors[thread_index][0]++;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset-step_size)*bitmap1_width+(x_plus_offset)] >>> 24;
                            if( pixel0 != pixel1 && pixel0 != 127 && pixel1 != 127 ) {
                                errors[thread_index][1]++;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset-step_size)*bitmap1_width+(x_plus_offset+step_size)] >>> 24;
                            if( pixel0 != pixel1 && pixel0 != 127 && pixel1 != 127 ) {
                                errors[thread_index][2]++;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset)*bitmap1_width+(x_plus_offset-step_size)] >>> 24;
                            if( pixel0 != pixel1 && pixel0 != 127 && pixel1 != 127 ) {
                                errors[thread_index][3]++;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset)*bitmap1_width+(x_plus_offset)] >>> 24;
                            if( pixel0 != pixel1 && pixel0 != 127 && pixel1 != 127 ) {
                                errors[thread_index][4]++;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset)*bitmap1_width+(x_plus_offset+step_size)] >>> 24;
                            if( pixel0 != pixel1 && pixel0 != 127 && pixel1 != 127 ) {
                                errors[thread_index][5]++;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset+step_size)*bitmap1_width+(x_plus_offset-step_size)] >>> 24;
                            if( pixel0 != pixel1 && pixel0 != 127 && pixel1 != 127 ) {
                                errors[thread_index][6]++;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset+step_size)*bitmap1_width+(x_plus_offset)] >>> 24;
                            if( pixel0 != pixel1 && pixel0 != 127 && pixel1 != 127 ) {
                                errors[thread_index][7]++;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset+step_size)*bitmap1_width+(x_plus_offset+step_size)] >>> 24;
                            if( pixel0 != pixel1 && pixel0 != 127 && pixel1 != 127 ) {
                                errors[thread_index][8]++;
                            }
                        }
                    }
                }
            }
            else {
                int sy = off_y, ey = off_y+this_height;
                while( sy*step_size+offset_y < step_size )
                    sy++;
                while( (ey-1)*step_size+offset_y >= bitmap1_height-step_size )
                    ey--;
                for(int cy=sy;cy<ey;cy++) {
                    int y = cy*step_size;
                    int y_plus_offset = y+offset_y;

                    fast_bitmap0[thread_index].getPixel(0, y); // force cache to cover rows needed by this row
                    int bitmap0_cache_y = fast_bitmap0[thread_index].getCacheY();
                    int y_rel_bitmap0_cache = y-bitmap0_cache_y;
                    int [] bitmap0_cache_pixels = fast_bitmap0[thread_index].getCachedPixelsI();

                    fast_bitmap1[thread_index].ensureCache(y_plus_offset-step_size, y_plus_offset+step_size); // force cache to cover rows needed by this row
                    int bitmap1_cache_y = fast_bitmap1[thread_index].getCacheY();
                    int y_rel_bitmap1_cache = y-bitmap1_cache_y;
                    int [] bitmap1_cache_pixels = fast_bitmap1[thread_index].getCachedPixelsI();
                    int y_rel_bitmap1_cache_plus_offset = y_rel_bitmap1_cache+offset_y;

                    int sx = off_x, ex = off_x+this_width;
                    while( sx*step_size+offset_x < step_size )
                        sx++;
                    while( (ex-1)*step_size+offset_x >= bitmap1_width-step_size )
                        ex--;
                    for(int cx=sx;cx<ex;cx++) {
                        int x = cx*step_size;
                        int x_plus_offset = x+offset_x;
                        {
                            int pixel0 = bitmap0_cache_pixels[y_rel_bitmap0_cache*bitmap0_width+x] >>> 24;

                            // unroll loops
                            int pixel1;
                            int diff;
                            final int overflow_check_c = 2000000000;

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset-step_size)*bitmap1_width+(x_plus_offset-step_size)] >>> 24;
                            diff = pixel1 - pixel0;
                            if( errors[thread_index][0] < overflow_check_c ) { // avoid risk of overflow
                                errors[thread_index][0] += diff*diff;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset-step_size)*bitmap1_width+(x_plus_offset)] >>> 24;
                            diff = pixel1 - pixel0;
                            if( errors[thread_index][1] < overflow_check_c ) { // avoid risk of overflow
                                errors[thread_index][1] += diff*diff;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset-step_size)*bitmap1_width+(x_plus_offset+step_size)] >>> 24;
                            diff = pixel1 - pixel0;
                            if( errors[thread_index][2] < overflow_check_c ) { // avoid risk of overflow
                                errors[thread_index][2] += diff*diff;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset)*bitmap1_width+(x_plus_offset-step_size)] >>> 24;
                            diff = pixel1 - pixel0;
                            if( errors[thread_index][3] < overflow_check_c ) { // avoid risk of overflow
                                errors[thread_index][3] += diff*diff;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset)*bitmap1_width+(x_plus_offset)] >>> 24;
                            diff = pixel1 - pixel0;
                            if( errors[thread_index][4] < overflow_check_c ) { // avoid risk of overflow
                                errors[thread_index][4] += diff*diff;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset)*bitmap1_width+(x_plus_offset+step_size)] >>> 24;
                            diff = pixel1 - pixel0;
                            if( errors[thread_index][5] < overflow_check_c ) { // avoid risk of overflow
                                errors[thread_index][5] += diff*diff;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset+step_size)*bitmap1_width+(x_plus_offset-step_size)] >>> 24;
                            diff = pixel1 - pixel0;
                            if( errors[thread_index][6] < overflow_check_c ) { // avoid risk of overflow
                                errors[thread_index][6] += diff*diff;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset+step_size)*bitmap1_width+(x_plus_offset)] >>> 24;
                            diff = pixel1 - pixel0;
                            if( errors[thread_index][7] < overflow_check_c ) { // avoid risk of overflow
                                errors[thread_index][7] += diff*diff;
                            }

                            pixel1 = bitmap1_cache_pixels[(y_rel_bitmap1_cache_plus_offset+step_size)*bitmap1_width+(x_plus_offset+step_size)] >>> 24;
                            diff = pixel1 - pixel0;
                            if( errors[thread_index][8] < overflow_check_c ) { // avoid risk of overflow
                                errors[thread_index][8] += diff*diff;
                            }
                        }
                    }
                }
            }
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int [] pixels, int off_x, int off_y, int this_width, int this_height) {
            // unused
            throw new RuntimeException("not implemented");
        }

        int [] getErrors() {
            int [] total_errors = new int[errors[0].length];
            // for each errors, add its entries to the total errors
            for(int [] error : errors) {
                for (int j=0;j<error.length;j++) {
                    total_errors[j] += error[j];
                }
            }
            return total_errors;
        }
    }

    /** Gain for dark values and gamma for bright ones, in pieces. */
    private static class Brighten {
        final float gain_A, gain_B;
        final float gamma;
        final float low_x;
        final float mid_x;
        final float max_x;

        Brighten(float gain, float gamma, float low_x, float mid_x, float max_x) {
            this.gamma = gamma;
            this.low_x = low_x;
            this.mid_x = mid_x;
            this.max_x = max_x;

            if( mid_x > low_x ) {
                this.gain_A = (gain * mid_x - low_x) / (mid_x - low_x);
                this.gain_B = low_x*mid_x*(1.0f-gain)/ (mid_x - low_x);
            }
            else {
                this.gain_A = 1.0f;
                this.gain_B = 0.0f;
            }
        }
    }

    /** Class to store floating point rgb values, along with luminance.
     */
    private static class RGBf_luminance {
        float fr, fg, fb;
        float lum;

        void setRGB(float fr, float fg, float fb) {
            this.fr = fr;
            this.fg = fg;
            this.fb = fb;
            this.lum = Math.max(Math.max(fr, fg), fb);
        }

        void setRGB(final float [] pixels_in_rgbf, int x, int y, int width) {
            int indx = (y*width+x)*3;
            setRGB(pixels_in_rgbf[indx], pixels_in_rgbf[indx+1], pixels_in_rgbf[indx+2]);
        }
    }

    static class AvgApplyFunction implements JavaImageProcessing.ApplyFunctionInterface {
        private final float [] pixels_rgbf; // output
        private final Bitmap bitmap_new; // new bitmap being added to the input
        private JavaImageProcessing.FastAccessBitmap [] fast_bitmap_new;
        private final Bitmap bitmap_orig; // original bitmap (first image)
        private JavaImageProcessing.FastAccessBitmap [] fast_bitmap_orig;
        private final int width, height;
        private final int offset_x_new, offset_y_new;
        private final float avg_factor;
        private final float wiener_C;
        private final float wiener_C_cutoff;

        final int radius = 2; // must be less than the radius we actually read from below

        AvgApplyFunction(float [] pixels_rgbf, Bitmap bitmap_new, Bitmap bitmap_orig, int width, int height, int offset_x_new, int offset_y_new, float avg_factor, float wiener_C, float wiener_C_cutoff) {
            this.pixels_rgbf = pixels_rgbf;
            this.bitmap_new = bitmap_new;
            this.bitmap_orig = bitmap_orig;
            this.width = width;
            this.height = height;
            this.offset_x_new = offset_x_new;
            this.offset_y_new = offset_y_new;
            this.avg_factor = avg_factor;
            this.wiener_C = wiener_C;
            this.wiener_C_cutoff = wiener_C_cutoff;
        }

        @Override
        public void init(int n_threads) {
            fast_bitmap_new = new JavaImageProcessing.FastAccessBitmap[n_threads];
            fast_bitmap_orig = new JavaImageProcessing.FastAccessBitmap[n_threads];

            for(int i=0;i<n_threads;i++) {
                fast_bitmap_new[i] = new JavaImageProcessing.FastAccessBitmap(bitmap_new);
                fast_bitmap_orig[i] = new JavaImageProcessing.FastAccessBitmap(bitmap_orig);
            }
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int off_x, int off_y, int this_width, int this_height) {
            apply(output, thread_index, (int[]) null, off_x, off_y, this_width, this_height);
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int [] pixels, int off_x, int off_y, int this_width, int this_height) {
            final float avg_factorp1 = avg_factor+1.0f;
            for(int y=off_y,c=0;y<off_y+this_height;y++) {
                int pixels_rgbf_indx = 3*y*width;
                if( y+offset_y_new < 0 || y+offset_y_new >= height ) {
                    if( pixels != null ) {
                        for(int x=off_x;x<off_x+this_width;x++,c++,pixels_rgbf_indx+=3) {
                            // this code is performance critical; note it's faster to avoid calls to Color.red/green/blue()
                            int color = pixels[c];

                            this.pixels_rgbf[pixels_rgbf_indx] = (float)((color >> 16) & 0xFF);
                            this.pixels_rgbf[pixels_rgbf_indx+1] = (float)((color >> 8) & 0xFF);
                            this.pixels_rgbf[pixels_rgbf_indx+2] = (float)(color & 0xFF);
                        }
                    }
                    // else leave pixels_rgbf unchanged for this row
                    continue;
                }

                fast_bitmap_orig[thread_index].getPixel(0, Math.min(y+2, height-1)); // force cache to cover rows needed by this row
                int bitmap_orig_cache_y = fast_bitmap_orig[thread_index].getCacheY();
                int y_rel_bitmap_orig_cache = y-bitmap_orig_cache_y;
                int [] bitmap_orig_cache_pixels = fast_bitmap_orig[thread_index].getCachedPixelsI();

                int y_new = y+offset_y_new;

                //fast_bitmap_new[thread_index].getPixel(0, y+offset_y_new); // force cache to cover row y
                fast_bitmap_new[thread_index].getPixel(0, Math.min(y_new+2, height-1)); // force cache to cover rows needed by this row
                int bitmap_new_cache_y = fast_bitmap_new[thread_index].getCacheY();
                int y_rel_bitmap_new_cache = y_new-bitmap_new_cache_y;
                int [] bitmap_new_cache_pixels = fast_bitmap_new[thread_index].getCachedPixelsI();

                for(int x=off_x;x<off_x+this_width;x++,pixels_rgbf_indx+=3) {
                    // this code is performance critical; note it's faster to avoid calls to Color.red/green/blue()

                    float pixel_avg_fr, pixel_avg_fg, pixel_avg_fb;
                    if( pixels != null ) {
                        // read from integer format
                        int color = pixels[c++];
                        pixel_avg_fr = (float)((color >> 16) & 0xFF);
                        pixel_avg_fg = (float)((color >> 8) & 0xFF);
                        pixel_avg_fb = (float)(color & 0xFF);
                    }
                    else {
                        // read from floating point format
                        pixel_avg_fr = this.pixels_rgbf[pixels_rgbf_indx];
                        pixel_avg_fg = this.pixels_rgbf[pixels_rgbf_indx+1];
                        pixel_avg_fb = this.pixels_rgbf[pixels_rgbf_indx+2];
                    }

                    int x_new = x+offset_x_new;
                    if( x_new >= 0 && x_new < width ) {
                        int pixel_new = bitmap_new_cache_pixels[y_rel_bitmap_new_cache*width+x_new];

                        float pixel_new_fr = (float)((pixel_new >> 16) & 0xFF);
                        float pixel_new_fg = (float)((pixel_new >> 8) & 0xFF);
                        float pixel_new_fb = (float)(pixel_new & 0xFF);

                        // temporal merging
                        // smaller value of wiener_C means stronger filter (i.e., less averaging)

                        // diff based on rgb

                        // diff based on neighbourhood [sampling a subset of pixels]
                        // this helps testAvg24, testAvg28, testAvg31, testAvg33, testAvg39
                        float L = 0.0f;
                        if( x-radius >= 0 && x+radius < width &&
                                y-radius >= 0 && y+radius < height &&
                                x_new-radius >= 0 && x_new+radius < width &&
                                y_new-radius >= 0 && y_new+radius < height ) {
                            final int n_pixels_c = 5; // number of pixels we read from

                            // average of diffs:

                            // unroll loop for performance:

                            int pixel_orig;
                            float pixel_orig_fr, pixel_orig_fg, pixel_orig_fb;
                            int pixel_new_sample;
                            float pixel_new_sample_fr, pixel_new_sample_fg, pixel_new_sample_fb;
                            float diff_r, diff_g, diff_b;

                            pixel_orig = bitmap_orig_cache_pixels[(y_rel_bitmap_orig_cache-2)*width+(x-2)];
                            pixel_orig_fr = (float)((pixel_orig >> 16) & 0xFF);
                            pixel_orig_fg = (float)((pixel_orig >> 8) & 0xFF);
                            pixel_orig_fb = (float)(pixel_orig & 0xFF);
                            pixel_new_sample = bitmap_new_cache_pixels[(y_rel_bitmap_new_cache-2)*width+(x_new-2)];
                            pixel_new_sample_fr = (float)((pixel_new_sample >> 16) & 0xFF);
                            pixel_new_sample_fg = (float)((pixel_new_sample >> 8) & 0xFF);
                            pixel_new_sample_fb = (float)(pixel_new_sample & 0xFF);
                            diff_r = pixel_orig_fr - pixel_new_sample_fr;
                            diff_g = pixel_orig_fg - pixel_new_sample_fg;
                            diff_b = pixel_orig_fb - pixel_new_sample_fb;
                            L += diff_r*diff_r + diff_g*diff_g + diff_b*diff_b;

                            pixel_orig = bitmap_orig_cache_pixels[(y_rel_bitmap_orig_cache-2)*width+(x+2)];
                            pixel_orig_fr = (float)((pixel_orig >> 16) & 0xFF);
                            pixel_orig_fg = (float)((pixel_orig >> 8) & 0xFF);
                            pixel_orig_fb = (float)(pixel_orig & 0xFF);
                            pixel_new_sample = bitmap_new_cache_pixels[(y_rel_bitmap_new_cache-2)*width+(x_new+2)];
                            pixel_new_sample_fr = (float)((pixel_new_sample >> 16) & 0xFF);
                            pixel_new_sample_fg = (float)((pixel_new_sample >> 8) & 0xFF);
                            pixel_new_sample_fb = (float)(pixel_new_sample & 0xFF);
                            diff_r = pixel_orig_fr - pixel_new_sample_fr;
                            diff_g = pixel_orig_fg - pixel_new_sample_fg;
                            diff_b = pixel_orig_fb - pixel_new_sample_fb;
                            L += diff_r*diff_r + diff_g*diff_g + diff_b*diff_b;

                            pixel_orig = bitmap_orig_cache_pixels[(y_rel_bitmap_orig_cache)*width+(x)];
                            pixel_orig_fr = (float)((pixel_orig >> 16) & 0xFF);
                            pixel_orig_fg = (float)((pixel_orig >> 8) & 0xFF);
                            pixel_orig_fb = (float)(pixel_orig & 0xFF);
                            pixel_new_sample_fr = pixel_new_fr;
                            pixel_new_sample_fg = pixel_new_fg;
                            pixel_new_sample_fb = pixel_new_fb;
                            diff_r = pixel_orig_fr - pixel_new_sample_fr;
                            diff_g = pixel_orig_fg - pixel_new_sample_fg;
                            diff_b = pixel_orig_fb - pixel_new_sample_fb;
                            L += diff_r*diff_r + diff_g*diff_g + diff_b*diff_b;

                            pixel_orig = bitmap_orig_cache_pixels[(y_rel_bitmap_orig_cache+2)*width+(x-2)];
                            pixel_orig_fr = (float)((pixel_orig >> 16) & 0xFF);
                            pixel_orig_fg = (float)((pixel_orig >> 8) & 0xFF);
                            pixel_orig_fb = (float)(pixel_orig & 0xFF);
                            pixel_new_sample = bitmap_new_cache_pixels[(y_rel_bitmap_new_cache+2)*width+(x_new-2)];
                            pixel_new_sample_fr = (float)((pixel_new_sample >> 16) & 0xFF);
                            pixel_new_sample_fg = (float)((pixel_new_sample >> 8) & 0xFF);
                            pixel_new_sample_fb = (float)(pixel_new_sample & 0xFF);
                            diff_r = pixel_orig_fr - pixel_new_sample_fr;
                            diff_g = pixel_orig_fg - pixel_new_sample_fg;
                            diff_b = pixel_orig_fb - pixel_new_sample_fb;
                            L += diff_r*diff_r + diff_g*diff_g + diff_b*diff_b;

                            pixel_orig = bitmap_orig_cache_pixels[(y_rel_bitmap_orig_cache+2)*width+(x+2)];
                            pixel_orig_fr = (float)((pixel_orig >> 16) & 0xFF);
                            pixel_orig_fg = (float)((pixel_orig >> 8) & 0xFF);
                            pixel_orig_fb = (float)(pixel_orig & 0xFF);
                            pixel_new_sample = bitmap_new_cache_pixels[(y_rel_bitmap_new_cache+2)*width+(x_new+2)];
                            pixel_new_sample_fr = (float)((pixel_new_sample >> 16) & 0xFF);
                            pixel_new_sample_fg = (float)((pixel_new_sample >> 8) & 0xFF);
                            pixel_new_sample_fb = (float)(pixel_new_sample & 0xFF);
                            diff_r = pixel_orig_fr - pixel_new_sample_fr;
                            diff_g = pixel_orig_fg - pixel_new_sample_fg;
                            diff_b = pixel_orig_fb - pixel_new_sample_fb;
                            L += diff_r*diff_r + diff_g*diff_g + diff_b*diff_b;

                            L /= n_pixels_c;
                        }
                        else {
                            float diff_r = pixel_avg_fr - pixel_new_fr;
                            float diff_g = pixel_avg_fg - pixel_new_fg;
                            float diff_b = pixel_avg_fb - pixel_new_fb;
                            L = diff_r*diff_r + diff_g*diff_g + diff_b*diff_b;
                        }

                        // debug mode: only works if limited to 2 images being merged

                        // diff based on luminance

                        // relative scaling:

                        if( L > wiener_C_cutoff ) {
                            // error too large, so no contribution for new image pixel
                            // stick with pixel_avg
                            // reduces ghosting in: testAvg13, testAvg25, testAvg26, testAvg29, testAvg31
                        }
                        else {
                            float weight = L/(L+wiener_C); // lower weight means more averaging
                            float weight1 = 1.0f-weight;
                            pixel_new_fr = weight * pixel_avg_fr + weight1 * pixel_new_fr;
                            pixel_new_fg = weight * pixel_avg_fg + weight1 * pixel_new_fg;
                            pixel_new_fb = weight * pixel_avg_fb + weight1 * pixel_new_fb;

                            pixel_avg_fr = (avg_factor*pixel_avg_fr + pixel_new_fr)/avg_factorp1;
                            pixel_avg_fg = (avg_factor*pixel_avg_fg + pixel_new_fg)/avg_factorp1;
                            pixel_avg_fb = (avg_factor*pixel_avg_fb + pixel_new_fb)/avg_factorp1;
                        }
                    }

                    this.pixels_rgbf[pixels_rgbf_indx] = pixel_avg_fr;
                    this.pixels_rgbf[pixels_rgbf_indx+1] = pixel_avg_fg;
                    this.pixels_rgbf[pixels_rgbf_indx+2] = pixel_avg_fb;
                }
            }
        }
    }

    static class AvgBrightenApplyFunction implements JavaImageProcessing.ApplyFunctionInterface {
        private final float [] pixels_in_rgbf;
        private final int width, height;
        private final Brighten brighten;
        private final float median_filter_strength, black_level, white_level;
        private final float [] value_to_gamma_scale_lut = new float[256]; // look up table for performance

        AvgBrightenApplyFunction(float [] pixels_in_rgbf, int width, int height, float gain, float gamma, float low_x, float mid_x, float max_x, float median_filter_strength, float black_level) {
            this.pixels_in_rgbf = pixels_in_rgbf;
            this.width = width;
            this.height = height;
            this.brighten = new Brighten(gain, gamma, low_x, mid_x, max_x);
            this.median_filter_strength = median_filter_strength;
            this.black_level = black_level;
            this.white_level = 255.0f / (255.0f - black_level);

            for(int value=0;value<256;value++) {
                float new_value =  (float)Math.pow(value/brighten.max_x, brighten.gamma) * 255.0f;
                value_to_gamma_scale_lut[value] = new_value / value;
            }
        }

        @Override
        public void init(int n_threads) {
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int off_x, int off_y, int this_width, int this_height) {
            int [] pixels_out = output.getCachedPixelsI();
            RGBf_luminance [] rgbf_luminances = new RGBf_luminance[5];
            for(int i=0;i<rgbf_luminances.length;i++) {
                rgbf_luminances[i] = new RGBf_luminance();
            }
            for(int y=off_y,c=0;y<off_y+this_height;y++) {
                int indx = (y*width+off_x)*3;
                for(int x=off_x;x<off_x+this_width;x++,c++) {
                    float fr = pixels_in_rgbf[indx++];
                    float fg = pixels_in_rgbf[indx++];
                    float fb = pixels_in_rgbf[indx++];

                    if( x > 0 && x < width-1 && y > 0 && y < height-1 )
                    {
                        // median filter for noise reduction
                        // performs better than spatial filter; reduces black/white speckles in: testAvg23,
                        // testAvg28, testAvg31, testAvg33
                        // note that one has to typically zoom to 400% to see the improvement

                        rgbf_luminances[0].setRGB(pixels_in_rgbf, x, y-1, width);
                        rgbf_luminances[1].setRGB(pixels_in_rgbf, x-1, y, width);
                        rgbf_luminances[2].setRGB(fr, fg, fb);
                        rgbf_luminances[3].setRGB(pixels_in_rgbf, x+1, y, width);
                        rgbf_luminances[4].setRGB(pixels_in_rgbf, x, y+1, width);

                        // if changing this code, see if the test code in UnitTest.findMedian() should be updated

                        // new faster version:
                        if( rgbf_luminances[0].lum > rgbf_luminances[1].lum ) {
                            RGBf_luminance temp_p = rgbf_luminances[0];
                            rgbf_luminances[0] = rgbf_luminances[1];
                            rgbf_luminances[1] = temp_p;
                        }
                        if( rgbf_luminances[3].lum > rgbf_luminances[4].lum ) {
                            RGBf_luminance temp_p = rgbf_luminances[3];
                            rgbf_luminances[3] = rgbf_luminances[4];
                            rgbf_luminances[4] = temp_p;
                        }
                        if( rgbf_luminances[0].lum > rgbf_luminances[3].lum ) {
                            RGBf_luminance temp_p = rgbf_luminances[0];
                            rgbf_luminances[0] = rgbf_luminances[3];
                            rgbf_luminances[3] = temp_p;

                            temp_p = rgbf_luminances[1];
                            rgbf_luminances[1] = rgbf_luminances[4];
                            rgbf_luminances[4] = temp_p;
                        }
                        if( rgbf_luminances[1].lum > rgbf_luminances[2].lum ) {
                            if( rgbf_luminances[2].lum > rgbf_luminances[3].lum ) {
                                if( rgbf_luminances[2].lum > rgbf_luminances[4].lum ) {
                                    RGBf_luminance temp_p = rgbf_luminances[2];
                                    rgbf_luminances[2] = rgbf_luminances[4];
                                    rgbf_luminances[4] = temp_p;
                                }
                                // else median is rgbf_luminances[2]
                            }
                            else {
                                if( rgbf_luminances[1].lum > rgbf_luminances[3].lum ) {
                                    RGBf_luminance temp_p = rgbf_luminances[2];
                                    rgbf_luminances[2] = rgbf_luminances[3];
                                    rgbf_luminances[3] = temp_p;
                                }
                                else {
                                    RGBf_luminance temp_p = rgbf_luminances[2];
                                    rgbf_luminances[2] = rgbf_luminances[1];
                                    rgbf_luminances[1] = temp_p;
                                }
                            }
                        }
                        else {
                            if( rgbf_luminances[1].lum > rgbf_luminances[3].lum ) {
                                if( rgbf_luminances[1].lum > rgbf_luminances[4].lum ) {
                                    RGBf_luminance temp_p = rgbf_luminances[2];
                                    rgbf_luminances[2] = rgbf_luminances[4];
                                    rgbf_luminances[4] = temp_p;
                                }
                                else {
                                    RGBf_luminance temp_p = rgbf_luminances[2];
                                    rgbf_luminances[2] = rgbf_luminances[1];
                                    rgbf_luminances[1] = temp_p;
                                }
                            }
                            else {
                                if( rgbf_luminances[2].lum > rgbf_luminances[3].lum ) {
                                    RGBf_luminance temp_p = rgbf_luminances[2];
                                    rgbf_luminances[2] = rgbf_luminances[3];
                                    rgbf_luminances[3] = temp_p;
                                }
                                // else median is rgbf_luminances[2]
                            }
                        }

                        // original slower version:

                        fr = (1.0f - median_filter_strength) * fr + median_filter_strength * rgbf_luminances[2].fr;
                        fg = (1.0f - median_filter_strength) * fg + median_filter_strength * rgbf_luminances[2].fg;
                        fb = (1.0f - median_filter_strength) * fb + median_filter_strength * rgbf_luminances[2].fb;
                    }

                    {
                        // spatial noise reduction filter, colour only
                        // if making changes to this (especially radius, C), run AvgTests - in particular, pay close
                        // attention to:
                        // testAvg6: don't want to make the postcard too blurry
                        // testAvg8: zoom in to 600%, ensure still appears reasonably sharp
                        // testAvg23: ensure we do reduce the noise, e.g., view around "vicks", without making the
                        // text blurry
                        // testAvg24: want to reduce the colour noise near the wall, but don't blur out detail, e.g.
                        // at the flowers
                        // testAvg31
                        // Also need to be careful of performance.
                        float old_value = fg; // use only green component for performance
                        float sum_fr = 0.0f;
                        float sum_fg = 0.0f;
                        float sum_fb = 0.0f;
                        int radius = 2;
                        int count = 0;
                        int sx = (x >= radius) ? x-radius : 0;
                        int ex = (x < width-radius) ? x+radius : width-1;
                        int sy = (y >= radius) ? y-radius : 0;
                        int ey = (y < height-radius) ? y+radius : height-1;
                        for(int cy=sy;cy<=ey;cy++) {
                            int this_indx = (cy*width+sx)*3;
                            for(int cx=sx;cx<=ex;cx++) {
                                {
                                    float this_fr = pixels_in_rgbf[this_indx++];
                                    float this_fg = pixels_in_rgbf[this_indx++];
                                    float this_fb = pixels_in_rgbf[this_indx++];
                                    {
                                        float this_value = this_fg; // use only green component for performance
                                        if( this_value > 0.5f ) {
                                            float scale = old_value/this_value;
                                            this_fr *= scale;
                                            this_fg *= scale;
                                            this_fb *= scale;
                                        }

                                        // use a wiener filter, so that more similar pixels have greater contribution
                                        // smaller value of C means stronger filter (i.e., less averaging)
                                        // for now set at same value as standard spatial filter above
                                        final float C = 32.0f;

                                        float diff_r = fr - this_fr;
                                        float diff_g = fg - this_fg;
                                        float diff_b = fb - this_fb;

                                        float L = diff_r*diff_r + diff_g*diff_g + diff_b*diff_b;
                                        float weight = L/(L+C);

                                        // faster version:
                                        this_fr = this_fr + weight * diff_r;
                                        this_fg = this_fg + weight * diff_g;
                                        this_fb = this_fb + weight * diff_b;
                                    }
                                    sum_fr += this_fr;
                                    sum_fg += this_fg;
                                    sum_fb += this_fb;
                                    count++;
                                }
                            }
                        }

                        fr = sum_fr / count;
                        fg = sum_fg / count;
                        fb = sum_fb / count;
                    }

                    {
                        // sharpen
                        // helps: testAvg12, testAvg16, testAvg23, testAvg30, testAvg32
                        if( x >= 1 && x < width-1 && y >= 1 && y < height-1 ) {
                            int indx00 = ((y-1)*width+(x-1))*3;
                            int indx10 = ((y-1)*width+(x))*3;
                            int indx20 = ((y-1)*width+(x+1))*3;

                            int indx01 = ((y)*width+(x-1))*3;
                            int indx21 = ((y)*width+(x+1))*3;

                            int indx02 = ((y+1)*width+(x-1))*3;
                            int indx12 = ((y+1)*width+(x))*3;
                            int indx22 = ((y+1)*width+(x+1))*3;

                            float fr00 = pixels_in_rgbf[indx00];
                            float fg00 = pixels_in_rgbf[indx00+1];
                            float fb00 = pixels_in_rgbf[indx00+2];
                            float fr10 = pixels_in_rgbf[indx10];
                            float fg10 = pixels_in_rgbf[indx10+1];
                            float fb10 = pixels_in_rgbf[indx10+2];
                            float fr20 = pixels_in_rgbf[indx20];
                            float fg20 = pixels_in_rgbf[indx20+1];
                            float fb20 = pixels_in_rgbf[indx20+2];

                            float fr01 = pixels_in_rgbf[indx01];
                            float fg01 = pixels_in_rgbf[indx01+1];
                            float fb01 = pixels_in_rgbf[indx01+2];
                            float fr21 = pixels_in_rgbf[indx21];
                            float fg21 = pixels_in_rgbf[indx21+1];
                            float fb21 = pixels_in_rgbf[indx21+2];

                            float fr02 = pixels_in_rgbf[indx02];
                            float fg02 = pixels_in_rgbf[indx02+1];
                            float fb02 = pixels_in_rgbf[indx02+2];
                            float fr12 = pixels_in_rgbf[indx12];
                            float fg12 = pixels_in_rgbf[indx12+1];
                            float fb12 = pixels_in_rgbf[indx12+2];
                            float fr22 = pixels_in_rgbf[indx22];
                            float fg22 = pixels_in_rgbf[indx22+1];
                            float fb22 = pixels_in_rgbf[indx22+2];

                            float blurred_fr = (fr00 + fr10 + fr20 + fr01 + 8.0f*fr + fr21 + fr02 + fr12 + fr22)/16.0f;
                            float blurred_fg = (fg00 + fg10 + fg20 + fg01 + 8.0f*fg + fg21 + fg02 + fg12 + fg22)/16.0f;
                            float blurred_fb = (fb00 + fb10 + fb20 + fb01 + 8.0f*fb + fb21 + fb02 + fb12 + fb22)/16.0f;
                            float shift_fr = 1.5f * (fr-blurred_fr);
                            float shift_fg = 1.5f * (fg-blurred_fg);
                            float shift_fb = 1.5f * (fb-blurred_fb);
                            final float threshold2 = 8*8;
                            if( shift_fr*shift_fr + shift_fg*shift_fg + shift_fb*shift_fb > threshold2 )
                            {
                                fr += shift_fr;
                                fg += shift_fg;
                                fb += shift_fb;
                            }

                            fr = Math.max(0.0f, Math.min(255.0f, fr));
                            fg = Math.max(0.0f, Math.min(255.0f, fg));
                            fb = Math.max(0.0f, Math.min(255.0f, fb));
                        }
                    }

                    fr = fr - black_level;
                    fg = fg - black_level;
                    fb = fb - black_level;
                    fr *= white_level;
                    fg *= white_level;
                    fb *= white_level;
                    fr = Math.max(0.0f, Math.min(255.0f, fr));
                    fg = Math.max(0.0f, Math.min(255.0f, fg));
                    fb = Math.max(0.0f, Math.min(255.0f, fb));

                    float value = Math.max(fr, fg);
                    value = Math.max(value, fb);

                    // apply piecewise function of gain vs gamma
                    if( value <= brighten.low_x ) {
                        // don't scale
                    }
                    else if( value <= brighten.mid_x ) {
                        // gain_A and gain_B should be set so that new_value meets the commented out code above
                        // This code is critical for performance!

                        float scale = (brighten.gain_A + brighten.gain_B/value);
                        fr *= scale;
                        fg *= scale;
                        fb *= scale;
                    }
                    else {
                        // use LUT for performance

                        float gamma_scale = value_to_gamma_scale_lut[(int)(value+0.5f)];

                        fr *= gamma_scale;
                        fg *= gamma_scale;
                        fb *= gamma_scale;
                    }

                    int r = (int)(fr+0.5f);
                    int g = (int)(fg+0.5f);
                    int b = (int)(fb+0.5f);

                    r = Math.max(0, Math.min(255, r));
                    g = Math.max(0, Math.min(255, g));
                    b = Math.max(0, Math.min(255, b));

                    // this code is performance critical; note it's faster to avoid calls to Color.argb()
                    pixels_out[c] = (255 << 24) | (r << 16) | (g << 8) | b;
                }
            }
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int [] pixels, int off_x, int off_y, int this_width, int this_height) {
            // unused
            throw new RuntimeException("not implemented");
        }
    }

    static class HDRApplyFunction implements JavaImageProcessing.ApplyFunctionInterface {
        private final float tonemap_scale; // for Reinhard
        private final float linear_scale;
        private final Bitmap bitmap0;
        JavaImageProcessing.FastAccessBitmap [] fast_bitmap0;
        private final Bitmap bitmap2;
        JavaImageProcessing.FastAccessBitmap [] fast_bitmap2;
        final int offset_x0;
        final int offset_y0;
        final int offset_x2;
        final int offset_y2;
        final int width;
        final int height;
        float [] parameter_A;
        float [] parameter_B;

        HDRApplyFunction(float tonemap_scale, float linear_scale, Bitmap bitmap0, Bitmap bitmap2, int offset_x0, int offset_y0, int offset_x2, int offset_y2, int width, int height, float [] parameter_A, float [] parameter_B) {
            this.tonemap_scale = tonemap_scale;
            this.linear_scale = linear_scale;
            this.bitmap0 = bitmap0;
            this.bitmap2 = bitmap2;
            this.offset_x0 = offset_x0;
            this.offset_y0 = offset_y0;
            this.offset_x2 = offset_x2;
            this.offset_y2 = offset_y2;
            this.width = width;
            this.height = height;

            if( parameter_A.length != parameter_B.length ) {
                throw new RuntimeException("unequal parameter lengths");
            }
            this.parameter_A = new float[parameter_A.length];
            System.arraycopy(parameter_A, 0, this.parameter_A, 0, parameter_A.length);
            this.parameter_B = new float[parameter_B.length];
            System.arraycopy(parameter_B, 0, this.parameter_B, 0, parameter_B.length);
        }

        @Override
        public void init(int n_threads) {
            fast_bitmap0 = new JavaImageProcessing.FastAccessBitmap[n_threads];
            fast_bitmap2 = new JavaImageProcessing.FastAccessBitmap[n_threads];
            for(int i=0;i<n_threads;i++) {
                fast_bitmap0[i] = new JavaImageProcessing.FastAccessBitmap(bitmap0);
                fast_bitmap2[i] = new JavaImageProcessing.FastAccessBitmap(bitmap2);
            }
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int off_x, int off_y, int this_width, int this_height) {
            // unused
            throw new RuntimeException("not implemented");
        }

        void tonemap(int[] out, float hdr_r, float hdr_g, float hdr_b) {
            // tonemap (Reinhard)
            float value = Math.max(hdr_r, hdr_g);
            value = Math.max(value, hdr_b);
            float scale = 255.0f / ( tonemap_scale + value );
            scale *= linear_scale;
            // shouldn't need to clamp - linear_scale should be such that values don't map to more than 255
            out[0] = (int)(scale * hdr_r + 0.5f);
            out[1] = (int)(scale * hdr_g + 0.5f);
            out[2] = (int)(scale * hdr_b + 0.5f);
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int [] pixels, int off_x, int off_y, int this_width, int this_height) {
            int [] pixels_out = output.getCachedPixelsI();

            // although we could move temp_rgb to a class member for performance, remember we'd have to have a version per-thread
            final int [] temp_rgb = new int[3];

            int pixel0_r, pixel0_g, pixel0_b;
            int pixel1_r, pixel1_g, pixel1_b;
            int pixel2_r, pixel2_g, pixel2_b;

            for(int y=off_y,c=0;y<off_y+this_height;y++) {
                fast_bitmap0[thread_index].ensureCache(y+offset_y0, y+offset_y0); // force cache to cover rows needed by this row
                int bitmap0_cache_y = fast_bitmap0[thread_index].getCacheY();
                int y_rel_bitmap0_cache = y-bitmap0_cache_y;
                int [] bitmap0_cache_pixels = fast_bitmap0[thread_index].getCachedPixelsI();

                fast_bitmap2[thread_index].ensureCache(y+offset_y2, y+offset_y2); // force cache to cover rows needed by this row
                int bitmap2_cache_y = fast_bitmap2[thread_index].getCacheY();
                int y_rel_bitmap2_cache = y-bitmap2_cache_y;
                int [] bitmap2_cache_pixels = fast_bitmap2[thread_index].getCachedPixelsI();

                for(int x=off_x;x<off_x+this_width;x++,c++) {
                    float this_parameter_A0 = parameter_A[0], this_parameter_B0 = parameter_B[0];
                    float this_parameter_A1 = parameter_A[1], this_parameter_B1 = parameter_B[1];
                    float this_parameter_A2 = parameter_A[2], this_parameter_B2 = parameter_B[2];

                    // middle image is not offset
                    int pixel1 = pixels[c];
                    pixel1_r = (pixel1 >> 16) & 0xFF;
                    pixel1_g = (pixel1 >> 8) & 0xFF;
                    pixel1_b = pixel1 & 0xFF;

                    if( x+offset_x0 >= 0 && y+offset_y0 >= 0 && x+offset_x0 < width && y+offset_y0 < height ) {
                        int pixel0 = bitmap0_cache_pixels[(y_rel_bitmap0_cache+offset_y0)*width+(x+offset_x0)];
                        pixel0_r = (pixel0 >> 16) & 0xFF;
                        pixel0_g = (pixel0 >> 8) & 0xFF;
                        pixel0_b = pixel0 & 0xFF;
                    }
                    else {
                        pixel0_r = pixel1_r;
                        pixel0_g = pixel1_g;
                        pixel0_b = pixel1_b;
                        this_parameter_A0 = this_parameter_A1;
                        this_parameter_B0 = this_parameter_B1;
                    }

                    if( x+offset_x2 >= 0 && y+offset_y2 >= 0 && x+offset_x2 < width && y+offset_y2 < height ) {
                        int pixel2 = bitmap2_cache_pixels[(y_rel_bitmap2_cache+offset_y2)*width+(x+offset_x2)];
                        pixel2_r = (pixel2 >> 16) & 0xFF;
                        pixel2_g = (pixel2 >> 8) & 0xFF;
                        pixel2_b = pixel2 & 0xFF;
                    }
                    else {
                        pixel2_r = pixel1_r;
                        pixel2_g = pixel1_g;
                        pixel2_b = pixel1_b;
                        this_parameter_A2 = this_parameter_A1;
                        this_parameter_B2 = this_parameter_B1;
                    }

                    float hdr_r = 0.0f;
                    float hdr_g = 0.0f;
                    float hdr_b = 0.0f;
                    float sum_weight = 0.0f;

                    // assumes 3 bitmaps, with middle bitmap being the "base" exposure, and first image being darker, third image being brighter
                    {
                        final float safe_range_c = 96.0f;
                        float rgb_r = pixel1_r;
                        float rgb_g = pixel1_g;
                        float rgb_b = pixel1_b;
                        float avg = (rgb_r+rgb_g+rgb_b) / 3.0f;
                        // avoid Math.abs as this line seems costly for performance:
                        float weight = 1.0f;
                        if( avg <= 127.5f ) {
                            // We now intentionally have the weights be non-symmetric, and have the weight fall to 0
                            // faster for dark pixels than bright pixels. This fixes ghosting problems of testHDR62,
                            // where we have very dark regions where we get ghosting between the middle and bright
                            // images, and the image is too dark for the deghosting algorithm below to resolve this.
                            // We're better off using smaller weight, so that more of the pixel comes from the
                            // bright image.
                            // This also gives improved lighting/colour in: testHDR1, testHDR2, testHDR11,
                            // testHDR12, testHDR21, testHDR52.
                            final float range_low_c = 32.0f;
                            final float range_high_c = 48.0f;
                            if( avg <= range_low_c ) {
                                weight = 0.0f;
                            }
                            else if( avg <= range_high_c ) {
                                weight = (avg - range_low_c) / (range_high_c - range_low_c);
                            }
                        }
                        else if( (avg - 127.5f)  > safe_range_c ) {
                            // scaling chosen so that 0 and 255 map to a non-zero weight of 0.01
                            weight = 1.0f - 0.99f * ((avg - 127.5f)  - safe_range_c) / (127.5f - safe_range_c);
                        }

                        // response function
                        rgb_r = this_parameter_A1 * rgb_r + this_parameter_B1;
                        rgb_g = this_parameter_A1 * rgb_g + this_parameter_B1;
                        rgb_b = this_parameter_A1 * rgb_b + this_parameter_B1;

                        hdr_r += weight * rgb_r;
                        hdr_g += weight * rgb_g;
                        hdr_b += weight * rgb_b;
                        sum_weight += weight;

                        if( weight < 1.0 ) {
                            float base_rgb_r = rgb_r;
                            float base_rgb_g = rgb_g;
                            float base_rgb_b = rgb_b;

                            // now look at a neighbour image
                            weight = 1.0f - weight;

                            if( avg <= 127.5f ) {
                                rgb_r = pixel2_r;
                                rgb_g = pixel2_g;
                                rgb_b = pixel2_b;
                                /* In some cases it can be that even on the neighbour image, the brightness is too
                                   dark/bright - but it should still be a better choice than the base image.
                                   If we change this (including say for handling more than 3 images), need to be
                                   careful of unpredictable effects. In particular, consider a pixel that is brightness
                                   255 on the base image. As the brightness on the neighbour image increases, we
                                   should expect that the resultant image also increases (or at least, doesn't
                                   decrease). See testHDR36 for such an example.
                                   */

                                rgb_r = this_parameter_A2 * rgb_r + this_parameter_B2;
                                rgb_g = this_parameter_A2 * rgb_g + this_parameter_B2;
                                rgb_b = this_parameter_A2 * rgb_b + this_parameter_B2;
                            }
                            else {
                                rgb_r = pixel0_r;
                                rgb_g = pixel0_g;
                                rgb_b = pixel0_b;
                                // see note above for why this is commented out

                                rgb_r = this_parameter_A0 * rgb_r + this_parameter_B0;
                                rgb_g = this_parameter_A0 * rgb_g + this_parameter_B0;
                                rgb_b = this_parameter_A0 * rgb_b + this_parameter_B0;
                            }

                            float value = Math.max(rgb_r, rgb_g);
                            value = Math.max(value, rgb_b);
                            if( value <= 250.0f )
                            {
                                // deghosting
                                // for overexposed pixels, we don't have a reliable value for that pixel, so we can't distinguish between
                                // pixels that are overexposed, and those that need deghosting, so we limit to value <= 250.0f
                                // tests that benefit from deghosting for dark pixels: testHDR2, testHDR9, testHDR19, testHDR21, testHDR30,
                                // testHDR35, testHDR37, testHDR40, testHDR41, testHDR42, testHDR44
                                // tests that benefit from deghosting for bright pixels: testHDR2, testHDR41, testHDR42
                                // for 127.5-avg = 96.0, we want wiener_C = wiener_C_lo
                                // for 127.5-avg = 127.5f, we want wiener_C = wiener_C_hi
                                final float wiener_C_lo = 2000.0f;
                                final float wiener_C_hi = 8000.0f;
                                float wiener_C = wiener_C_lo; // higher value means more HDR but less ghosting
                                float xx = Math.abs( value - 127.5f ) - 96.0f;
                                if( xx > 0.0f ) {
                                    final float scale = (wiener_C_hi-wiener_C_lo)/(127.5f-96.0f);
                                    wiener_C = wiener_C_lo + xx*scale;
                                }
                                float diff_r = base_rgb_r - rgb_r;
                                float diff_g = base_rgb_g - rgb_g;
                                float diff_b = base_rgb_b - rgb_b;
                                float L = (diff_r*diff_r) + (diff_g*diff_g) + (diff_b*diff_b);
                                float ghost_weight = L/(L+wiener_C);
                                rgb_r = ghost_weight * base_rgb_r + (1.0f-ghost_weight) * rgb_r;
                                rgb_g = ghost_weight * base_rgb_g + (1.0f-ghost_weight) * rgb_g;
                                rgb_b = ghost_weight * base_rgb_b + (1.0f-ghost_weight) * rgb_b;
                            }

                            hdr_r += weight * rgb_r;
                            hdr_g += weight * rgb_g;
                            hdr_b += weight * rgb_b;
                            sum_weight += weight;

                            // testing: make all non-safe images purple:
                        }
                    }

                    hdr_r /= sum_weight;
                    hdr_g /= sum_weight;
                    hdr_b /= sum_weight;

                    tonemap(temp_rgb, hdr_r, hdr_g, hdr_b);

                    // this code is performance critical; note it's faster to avoid calls to Color.argb()
                    pixels_out[c] = (255 << 24) | (temp_rgb[0] << 16) | (temp_rgb[1] << 8) | temp_rgb[2];
                }
            }
        }
    }

    static class AdjustHistogramApplyFunction implements JavaImageProcessing.ApplyFunctionInterface {
        private final float hdr_alpha; // 0.0 means no change, 1.0 means fully equalise
        private final int n_tiles;
        private final int width;
        private final int height;
        private final int [] c_histogram;

        AdjustHistogramApplyFunction(float hdr_alpha, int n_tiles, int width, int height, int [] c_histogram) {
            this.hdr_alpha = hdr_alpha;
            this.n_tiles = n_tiles;
            this.width = width;
            this.height = height;
            this.c_histogram = c_histogram;
        }

        private int getEqualValue(int histogram_offset, int value) {
            int cdf_v = c_histogram[histogram_offset+value];
            int cdf_0 = c_histogram[histogram_offset];
            int n_pixels = c_histogram[histogram_offset+255];
            float num = (float)(cdf_v - cdf_0);
            float den = (float)(n_pixels - cdf_0);
            int equal_value = (int)( 255.0f * (num/den) ); // value that we should choose to fully equalise the histogram
            return equal_value;
        }

        @Override
        public void init(int n_threads) {
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int off_x, int off_y, int this_width, int this_height) {
            // unused
            throw new RuntimeException("not implemented");
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int [] pixels, int off_x, int off_y, int this_width, int this_height) {
            int [] pixels_out = output.getCachedPixelsI();
            for(int y=off_y,c=0;y<off_y+this_height;y++) {
                for(int x=off_x;x<off_x+this_width;x++,c++) {
                    // this code is performance critical; note it's faster to avoid calls to Color.red/green/blue()
                    int color = pixels[c];
                    int r = (color >> 16) & 0xFF;
                    int g = (color >> 8) & 0xFF;
                    int b = color & 0xFF;

                    int value = Math.max(r, g);
                    value = Math.max(value, b);

                    float tx = ((float)x*n_tiles)/(float)width - 0.5f;
                    float ty = ((float)y*n_tiles)/(float)height - 0.5f;

                    // inline floor for performance
                    int ix = tx >= 0.0 ? (int)tx : (int)tx - 1;
                    int iy = ty >= 0.0 ? (int)ty : (int)ty - 1;

                    int equal_value;
                    if( ix >= 0 && ix < n_tiles-1 && iy >= 0 && iy < n_tiles-1 ) {
                        int histogram_offset00 = 256*(ix*n_tiles+iy);
                        int histogram_offset10 = 256*((ix+1)*n_tiles+iy);
                        int histogram_offset01 = 256*(ix*n_tiles+iy+1);
                        int histogram_offset11 = 256*((ix+1)*n_tiles+iy+1);
                        int equal_value00 = getEqualValue(histogram_offset00, value);
                        int equal_value10 = getEqualValue(histogram_offset10, value);
                        int equal_value01 = getEqualValue(histogram_offset01, value);
                        int equal_value11 = getEqualValue(histogram_offset11, value);
                        float alpha = tx - ix;
                        float beta = ty - iy;

                        float equal_value0 = (1.0f-alpha)*equal_value00 + alpha*equal_value10;
                        float equal_value1 = (1.0f-alpha)*equal_value01 + alpha*equal_value11;
                        equal_value = (int)((1.0f-beta)*equal_value0 + beta*equal_value1);
                    }
                    else if( ix >= 0 && ix < n_tiles-1 ) {
                        int this_y = (iy<0) ? iy+1 : iy;
                        int histogram_offset0 = 256*(ix*n_tiles+this_y);
                        int histogram_offset1 = 256*((ix+1)*n_tiles+this_y);
                        int equal_value0 = getEqualValue(histogram_offset0, value);
                        int equal_value1 = getEqualValue(histogram_offset1, value);
                        float alpha = tx - ix;
                        equal_value = (int)((1.0f-alpha)*equal_value0 + alpha*equal_value1);
                    }
                    else if( iy >= 0 && iy < n_tiles-1 ) {
                        int this_x = (ix<0) ? ix+1 : ix;
                        int histogram_offset0 = 256*(this_x*n_tiles+iy);
                        int histogram_offset1 = 256*(this_x*n_tiles+iy+1);
                        int equal_value0 = getEqualValue(histogram_offset0, value);
                        int equal_value1 = getEqualValue(histogram_offset1, value);
                        float beta = ty - iy;
                        equal_value = (int)((1.0f-beta)*equal_value0 + beta*equal_value1);
                    }
                    else {
                        int this_x = (ix<0) ? ix+1 : ix;
                        int this_y = (iy<0) ? iy+1 : iy;
                        int histogram_offset = 256*(this_x*n_tiles+this_y);
                        equal_value = getEqualValue(histogram_offset, value);
                    }

                    int new_value = (int)( (1.0f-hdr_alpha) * value + hdr_alpha * equal_value );

                    float scale = ((float)new_value) / (float)value;

                    // need to add +0.5 so that we round to nearest - particularly important as due to floating point rounding, we
                    // can end up with incorrect behaviour even when new_value==value!
                    r = Math.min(255, (int)(r * scale + 0.5f));
                    g = Math.min(255, (int)(g * scale + 0.5f));
                    b = Math.min(255, (int)(b * scale + 0.5f));
                    // this code is performance critical; note it's faster to avoid calls to Color.argb()
                    pixels_out[c] = (255 << 24) | (r << 16) | (g << 8) | b;
                }
            }
        }
    }

    /** The histogram of max(r, g, b). */
    static class ComputeHistogramApplyFunction implements JavaImageProcessing.ApplyFunctionInterface {
        private int [][] histograms = null;
        private float [] pixels_rgb_f;
        private int pixels_width;
        /** For use when we want to operate over a full pixel array, instead of an input supplied to applyFunction().
         */
        void setPixelsRGBf(float [] pixels_rgb_f, int pixels_width) {
            this.pixels_rgb_f = pixels_rgb_f;
            this.pixels_width = pixels_width;
        }

        @Override
        public void init(int n_threads) {
            histograms = new int[n_threads][];
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int off_x, int off_y, int this_width, int this_height) {
            // version for operating on the supplied floating point array in rgb format
            if( histograms[thread_index] == null )
                histograms[thread_index] = new int[256];
            for(int y=off_y;y<off_y+this_height;y++) {
                int indx = 3*(y*pixels_width+off_x);
                for(int x=off_x;x<off_x+this_width;x++) {
                    int r = (int)(pixels_rgb_f[indx++]+0.5f);
                    int g = (int)(pixels_rgb_f[indx++]+0.5f);
                    int b = (int)(pixels_rgb_f[indx++]+0.5f);
                    int value = Math.max(r, g);
                    value = Math.max(value, b);
                    value = Math.min(value, 255);
                    value = Math.max(value, 0);
                    histograms[thread_index][value]++;
                }
            }
        }

        @Override
        public void apply(JavaImageProcessing.CachedBitmap output, int thread_index, int [] pixels, int off_x, int off_y, int this_width, int this_height) {
            if( histograms[thread_index] == null )
                histograms[thread_index] = new int[256];

            for(int c=0;c<this_width*this_height;c++) {
                // this code is performance critical; note it's faster to avoid calls to Color.red/green/blue()
                int color = pixels[c];
                int value = Math.max( (color >> 16) & 0xFF, (color >> 8) & 0xFF );
                value = Math.max( value, color & 0xFF );
                histograms[thread_index][value]++;
            }
        }

        public int [] getHistogram() {
            int [] total_histogram = new int[histograms[0].length];
            // for each histogram, add its entries to the total histogram
            for(int [] histogram : histograms) {
                for (int j=0;j<histogram.length;j++) {
                    total_histogram[j] += histogram[j];
                }
            }
            return total_histogram;
        }
    }
}
