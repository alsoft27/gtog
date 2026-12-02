package com.gtog.event.domain.model;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventCommentTest {
	private static final EventComment.Author HOST = new EventComment.Author(EventComment.AuthorType.HOST, "host", "Host");
	private static final EventComment.Author GUEST = new EventComment.Author(EventComment.AuthorType.GUEST, "guest", "Guest");

	@Test
	void preservesPlainTextSpacingAndUnicodeWhileNormalizingTheEdgesAndLineEndings() {
		assertThat(EventComment.normalizeText(" \u00a0<img>  👨‍👩‍👧‍👦\r\nsegunda línea\r ")).isEqualTo("<img>  👨‍👩‍👧‍👦\nsegunda línea");
		assertThat(EventComment.normalizeText("🎉".repeat(500))).isEqualTo("🎉".repeat(500));
		assertThatThrownBy(() -> EventComment.normalizeText("🎉".repeat(501))).isInstanceOf(EventCommentException.class);
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = {" \t\r\n\u00a0", "\u0000texto", "\uD800"})
	void rejectsBlankTextAndInvalidCodePoints(String input) {
		assertThatThrownBy(() -> EventComment.normalizeText(input)).isInstanceOf(EventCommentException.class);
	}

	@ParameterizedTest
	@EnumSource(EventStatus.class)
	void appliesLifecycleAndAuthorModeration(EventStatus status) {
		var host = new EventCommentPolicy(status, HOST);
		var guest = new EventCommentPolicy(status, GUEST);
		var own = new EventComment("one", "event", GUEST, "text", Instant.EPOCH);
		var other = new EventComment("two", "event", HOST, "text", Instant.EPOCH);

		assertThat(host.canPost()).isEqualTo(status != EventStatus.CANCELLED);
		assertThat(host.canDelete(own)).isEqualTo(host.canPost());
		assertThat(guest.canPost()).isEqualTo(status == EventStatus.PUBLISHED || status == EventStatus.FINISHED);
		assertThat(guest.canDelete(own)).isEqualTo(guest.canPost());
		assertThat(guest.canDelete(other)).isFalse();
	}

	@Test
	void usesFixedIntervalsAndWholeSecondsForRetryAfter() {
		assertThat(EventCommentPolicy.postingBucket(Instant.ofEpochMilli(9_999))).isZero();
		assertThat(EventCommentPolicy.retryAfterSeconds(Instant.ofEpochMilli(9_999))).isOne();
		assertThat(EventCommentPolicy.postingBucket(Instant.ofEpochMilli(10_000))).isOne();
		assertThat(EventCommentPolicy.retryAfterSeconds(Instant.ofEpochMilli(10_000))).isEqualTo(10);
	}
}
