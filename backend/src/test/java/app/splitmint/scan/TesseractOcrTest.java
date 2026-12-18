package app.splitmint.scan;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

class TesseractOcrTest {
    @Test
    void smallPhotosAreEnlargedAndHugeOnesShrunkToGrayscale() {
        var small = TesseractOcr.prepare(new BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB));
        assertThat(small.getWidth()).isEqualTo(1200);
        assertThat(small.getType()).isEqualTo(BufferedImage.TYPE_BYTE_GRAY);
        var big = TesseractOcr.prepare(new BufferedImage(4000, 6000, BufferedImage.TYPE_INT_RGB));
        assertThat(big.getHeight()).isEqualTo(2000);
    }

    @Test
    void aMissingProgramSwitchesScanningOffInsteadOfFailingStartup() {
        assertThat(new TesseractOcr("/nonexistent/tesseract").available()).isFalse();
    }
}
