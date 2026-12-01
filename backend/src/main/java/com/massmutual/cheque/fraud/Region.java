package com.massmutual.cheque.fraud;

import java.util.List;

/** Page coordinates [x0, y0, x1, y1] in pixels of the analysed page image. The browser draws it over the original image. */
public record Region(int page, List<Integer> bbox) {
    public Region {
        bbox = List.copyOf(bbox);
    }
}
