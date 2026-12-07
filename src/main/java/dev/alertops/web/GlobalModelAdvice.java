package dev.alertops.web;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice(annotations = Controller.class)
class GlobalModelAdvice {

	private final RoleHierarchy roleHierarchy;

	GlobalModelAdvice(RoleHierarchy roleHierarchy) {
		this.roleHierarchy = roleHierarchy;
	}

	@ModelAttribute("currentUser")
	CurrentUser currentUser(Authentication authentication) {
		return CurrentUser.from(authentication, this.roleHierarchy);
	}

	@ModelAttribute("currentPath")
	String currentPath(HttpServletRequest request) {
		return request.getRequestURI().substring(request.getContextPath().length());
	}

}
