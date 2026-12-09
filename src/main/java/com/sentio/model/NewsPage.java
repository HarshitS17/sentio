package com.sentio.model;

import java.util.List;

public record NewsPage(List<NewsArticleResponse> items, String nextCursor) {}
