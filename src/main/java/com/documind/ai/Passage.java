package com.documind.ai;

/** A numbered excerpt handed to the answer model as evidence. */
public record Passage(int number, String documentName, int pageStart, int pageEnd, String text) {

    public String pageLabel() {
        return pageStart == pageEnd
                ? "page " + pageStart
                : "pages " + pageStart + "-" + pageEnd;
    }
}
