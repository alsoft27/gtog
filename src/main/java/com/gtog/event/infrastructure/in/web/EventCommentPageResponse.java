package com.gtog.event.infrastructure.in.web;

import java.util.List;

public record EventCommentPageResponse(List<EventCommentResponse> items, String nextCursor, boolean canPost) {}
