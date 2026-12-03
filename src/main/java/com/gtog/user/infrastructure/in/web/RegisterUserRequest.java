package com.gtog.user.infrastructure.in.web;

public record RegisterUserRequest(String name, String email) {
	@Override public String toString() { return "RegisterUserRequest[redacted]"; }
}
