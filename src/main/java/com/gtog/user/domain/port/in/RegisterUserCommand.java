package com.gtog.user.domain.port.in;

public record RegisterUserCommand(String name, String email) {
	@Override public String toString() { return "RegisterUserCommand[redacted]"; }
}
