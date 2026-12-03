package com.consultai.config;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Forwards frontend SPA history routes to {@code /index.html}.
 */
@Controller
public class SpaForwardController {

    @GetMapping({"/login", "/chat", "/chat/{*path}", "/admin", "/admin/{*path}"})
    public String forwardSpa() {
        return "forward:/index.html";
    }
}
