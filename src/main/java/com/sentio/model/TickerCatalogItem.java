package com.sentio.model;

/** Catalog data intentionally contains only configured facts; no company metadata is fabricated. */
public record TickerCatalogItem(String symbol, String trackingStatus) {}
