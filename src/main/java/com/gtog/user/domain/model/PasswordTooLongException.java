package com.gtog.user.domain.model;

public class PasswordTooLongException extends UserDomainException {
	public PasswordTooLongException() { super("Password must not exceed 72 UTF-8 bytes"); }
}
