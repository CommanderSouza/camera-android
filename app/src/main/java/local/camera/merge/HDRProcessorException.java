/*
 * From Open Camera's HDRProcessorException.java, copyright Mark Harman, https://opencamera.org.uk/
 * (commit f8e19e4 of https://git.code.sf.net/p/opencamera/code), GPL-3.0-or-later.
 */
package local.camera.merge;

public class HDRProcessorException extends Exception {
    static final int UNEQUAL_SIZES = 1; // images not of the same resolution

    private final int code;

    HDRProcessorException(int code) {
        super("error " + code);
        this.code = code;
    }

    public int getCode() {
        return code;
    }
}
