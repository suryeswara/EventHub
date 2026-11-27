package com.seatreserve.web;

import com.seatreserve.user.User;
import com.seatreserve.user.UserService;
import com.seatreserve.web.WebForms.RegisterForm;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequiredArgsConstructor
@Slf4j
public class WebAuthController {

    private final UserService userService;
    private final Environment environment;

    @GetMapping("/login")
    public String loginPage(Model model) {
        // Demo accounts are only listed while the dev profile is active.
        model.addAttribute("showDemoAccounts", environment.acceptsProfiles(Profiles.of("dev")));
        return "auth/login";
    }

    @GetMapping("/register")
    public String registerPage(Model model) {
        if (!model.containsAttribute("form")) {
            model.addAttribute("form", new RegisterForm("", "", User.Role.CUSTOMER));
        }
        return "auth/register";
    }

    @PostMapping("/register")
    public String handleRegister(
            @Valid @ModelAttribute("form") RegisterForm form,
            BindingResult bindingResult,
            RedirectAttributes redirectAttributes,
            Model model
    ) {
        if (bindingResult.hasErrors()) {
            return "auth/register";
        }

        try {
            userService.register(form.email(), form.password(), form.role());
            log.info("Web registration successful for email={}", form.email());
            redirectAttributes.addFlashAttribute("successMessage",
                    "Your account is ready. Sign in to continue.");
            return "redirect:/login";
        } catch (IllegalArgumentException ex) {
            bindingResult.rejectValue("email", "duplicate", ex.getMessage());
            return "auth/register";
        }
    }
}
