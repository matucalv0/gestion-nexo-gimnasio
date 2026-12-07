package com.nexo.gestion.controller;


import com.nexo.gestion.dto.UsuarioLoginDTO;
import com.nexo.gestion.dto.UsuarioLoginResponseDTO;
import com.nexo.gestion.security.JwtService;
import com.nexo.gestion.security.TokenBlacklistService;
import com.nexo.gestion.services.AuthService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.http.CacheControl;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.List;

@RestController
@RequestMapping("/auth")
public class AuthController {
    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final AuthService authService;
    private final JwtService jwtService;
    private final TokenBlacklistService tokenBlacklistService;
    private final boolean cookieSecure;

    public AuthController(AuthService authService, JwtService jwtService,
                          TokenBlacklistService tokenBlacklistService,
                          @Value("${app.cookie.secure:false}") boolean cookieSecure) {
        this.authService = authService;
        this.jwtService = jwtService;
        this.tokenBlacklistService = tokenBlacklistService;
        this.cookieSecure = cookieSecure;
    }

    public record SessionDTO(String username, List<String> roles) {}

    @GetMapping("/me")
    public ResponseEntity<SessionDTO> me(Authentication authentication) {
        var roles = authentication.getAuthorities().stream()
                .map(authority -> authority.getAuthority())
                .sorted()
                .toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new SessionDTO(authentication.getName(), roles));
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, String>> login(@jakarta.validation.Valid @RequestBody UsuarioLoginDTO usuarioLoginDTO, jakarta.servlet.http.HttpServletResponse response) {
        log.debug("Intentando login para usuario: {}", usuarioLoginDTO.username());
        String token = authService.login(usuarioLoginDTO);

        // Crear Cookie HttpOnly con SameSite=Strict para prevenir CSRF
        jakarta.servlet.http.Cookie cookie = new jakarta.servlet.http.Cookie("jwt", token);
        cookie.setHttpOnly(true);
        cookie.setSecure(cookieSecure);
        cookie.setPath("/");
        cookie.setMaxAge(4 * 60 * 60); // 4 horas (alineado con JWT expiration)
        cookie.setAttribute("SameSite", "Strict");

        response.addCookie(cookie);

        // Extraer claims de forma segura via JwtService
        io.jsonwebtoken.Claims claims = jwtService.extraerClaims(token);

        Map<String, String> body = new java.util.HashMap<>();
        body.put("mensaje", "Login exitoso");
        body.put("username", claims.getSubject());
        body.put("rol", claims.get("roles") != null ? claims.get("roles").toString() : "");
        if (claims.get("dni") != null) {
            body.put("dniEmpleado", claims.get("dni").toString());
        }
        return ResponseEntity.ok(body);
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout(jakarta.servlet.http.HttpServletRequest request,
                                                      jakarta.servlet.http.HttpServletResponse response) {
        // RC-4: Blacklist del token actual para revocación server-side
        if (request.getCookies() != null) {
            for (jakarta.servlet.http.Cookie c : request.getCookies()) {
                if ("jwt".equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
                    try {
                        io.jsonwebtoken.Claims claims = jwtService.extraerClaims(c.getValue());
                        tokenBlacklistService.blacklist(c.getValue(), claims.getExpiration().getTime());
                    } catch (Exception ignored) {
                        // Token inválido o expirado — no hace falta blacklistear
                    }
                }
            }
        }

        jakarta.servlet.http.Cookie cookie = new jakarta.servlet.http.Cookie("jwt", "");
        cookie.setHttpOnly(true);
        cookie.setSecure(cookieSecure);
        cookie.setPath("/");
        cookie.setMaxAge(0);
        cookie.setAttribute("SameSite", "Strict");

        response.addCookie(cookie);
        return ResponseEntity.ok(Map.of("mensaje", "Logout exitoso"));
    }
}
