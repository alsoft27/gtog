package com.gtog.user.infrastructure.in.web;


import com.gtog.shared.operational.infrastructure.OperationalControl;
import static com.gtog.shared.operational.Operation.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gtog.user.domain.port.in.RegisterUserCommand;
import com.gtog.user.domain.port.in.RegisterUserUseCase;
import com.gtog.user.infrastructure.out.security.AuthenticatedUser;
import com.gtog.user.infrastructure.out.security.SessionInvalidationAdapter;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication", description = "Registro e inicio de sesion del anfitrion")
public class AuthController {

	private final RegisterUserUseCase registerUserUseCase;
	private final AuthenticationManager authenticationManager;
	private final SessionAuthenticationStrategy sessionAuthenticationStrategy;
	private final SessionInvalidationAdapter sessions;

	public AuthController(RegisterUserUseCase registerUserUseCase, AuthenticationManager authenticationManager,
			SessionAuthenticationStrategy sessionAuthenticationStrategy, SessionInvalidationAdapter sessions) {
		this.registerUserUseCase = registerUserUseCase;
		this.authenticationManager = authenticationManager;
		this.sessionAuthenticationStrategy = sessionAuthenticationStrategy;
		this.sessions = sessions;
	}

	@Operation(summary = "Solicita el registro de un anfitrión",
			description = "Registro pendiente con nombre y correo. Envío asíncrono y respuesta uniforme con CSRF.")
	@ApiResponses({
			@ApiResponse(responseCode = "202", description = "Solicitud recibida; sin cuerpo"),
			@ApiResponse(responseCode = "400", description = "Cuerpo inválido"),
			@ApiResponse(responseCode = "403", description = "CSRF ausente o inválido"),
			@ApiResponse(responseCode = "422", description = "Nombre o correo inválidos") })
	@PostMapping("/register")
	@OperationalControl(USER_REGISTRATION)
	public ResponseEntity<Void> register(@RequestBody RegisterUserRequest request) {
		registerUserUseCase.register(new RegisterUserCommand(request.name(), request.email()));
		return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).build();
	}

	@Operation(summary = "Inicia sesion",
			description = "Autentica al anfitrion, cambia el identificador de una sesion previa y registra la sesion en el servidor. "
					+ "No emite ni renueva la cookie CSRF al autenticar. "
					+ "Requiere el token CSRF en la cabecera X-XSRF-TOKEN para evitar login-CSRF.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Sesion autenticada.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = AuthUserResponse.class))),
			@ApiResponse(responseCode = "400", description = "Faltan credenciales o el cuerpo tiene un formato invalido.",
					content = @Content),
			@ApiResponse(responseCode = "401", description = "Credenciales incorrectas.",
					content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
							schema = @Schema(implementation = ProblemDetail.class))),
			@ApiResponse(responseCode = "403", description = "Falta el token CSRF o no es valido.",
					content = @Content) })
	@PostMapping("/login")
	@OperationalControl(LOGIN)
	public ResponseEntity<AuthUserResponse> login(@Valid @RequestBody LoginRequest request,
			HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
		Authentication auth = authenticationManager.authenticate(
				new UsernamePasswordAuthenticationToken(request.email(), request.password()));
		AuthenticatedUser principal = (AuthenticatedUser) auth.getPrincipal();
		sessions.registerWithCurrentCredentials(principal, () -> {
			sessionAuthenticationStrategy.onAuthentication(auth, httpRequest, httpResponse);
			var context = SecurityContextHolder.createEmptyContext();
			context.setAuthentication(auth);
			SecurityContextHolder.setContext(context);
			httpRequest.getSession(true).setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
		});
		return ResponseEntity.ok(new AuthUserResponse(
				principal.getUserId(), principal.getName(), principal.getUsername(), principal.getTimeZone(), principal.isEmailVerified()));
	}
}
