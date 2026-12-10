package com.gtog.event.infrastructure.in.web;

import java.nio.charset.StandardCharsets;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

final class InvitationCalendarResponse {
	private InvitationCalendarResponse() {}

	static ResponseEntity<byte[]> from(byte[] calendar) {
		return ResponseEntity.ok().contentType(new MediaType("text", "calendar", StandardCharsets.UTF_8))
				.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("event.ics").build().toString())
				.cacheControl(CacheControl.noStore()).body(calendar);
	}
}
