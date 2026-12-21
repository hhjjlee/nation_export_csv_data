package com.ireum.renamer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PhotoSampleTest {
    @Test public void smallPhotos_areNotShrunk() {
        assertEquals(1, PhotoSample.sampleSize(800, 600, 1280));
        assertEquals(1, PhotoSample.sampleSize(1280, 720, 1280));
    }

    @Test public void largePhotos_shrinkByPowersOfTwoButStayAtLeastTheLimit() {
        assertEquals(2, PhotoSample.sampleSize(4000, 3000, 1280));
        assertEquals(4, PhotoSample.sampleSize(8000, 6000, 1280));
        for (int side : new int[] {2561, 4032, 9000, 12000}) {
            int size = PhotoSample.sampleSize(side, side / 2, 1280);
            assertTrue(side / size >= 1280);
            assertTrue(side / (size * 2) < 1280);
        }
    }

    @Test public void sentSize_neverExceedsTheLimitAndKeepsTheShape() {
        assertEquals(1280, PhotoSample.fit(2016, 1512, 1280)[0]);
        assertEquals(960, PhotoSample.fit(2016, 1512, 1280)[1]);
        assertEquals(720, PhotoSample.fit(1512, 2688, 1280)[0]);
        assertEquals(1280, PhotoSample.fit(1512, 2688, 1280)[1]);
        // 작은 사진은 키우지 않는다.
        assertEquals(800, PhotoSample.fit(800, 600, 1280)[0]);
        assertEquals(600, PhotoSample.fit(800, 600, 1280)[1]);
        // 아주 길쭉한 사진도 한 변이 0이 되지 않는다.
        assertEquals(1, PhotoSample.fit(20000, 3, 1280)[1]);
    }
}
