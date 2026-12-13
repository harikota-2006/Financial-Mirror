package org.financialmirror;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import jakarta.servlet.http.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

@Controller
class AuthController {
    private static final String GENERIC = "If the address is eligible, a code will arrive shortly.";
    private static final Set<String> PAGES = Set.of("register", "login", "verify", "forgot", "reset", "mfa", "enroll");
    private record Pending(UUID owner, long version, Instant until, byte[] enrollment) {}
    private final Accounts accounts;
    private final AccountDelivery delivery;
    private final RateLimit rate;
    private final Clock clock;
    private final HttpSessionSecurityContextRepository contexts;

    AuthController(Accounts accounts, AccountDelivery delivery, RateLimit rate, Clock clock, HttpSessionSecurityContextRepository contexts) {
        this.accounts = accounts;
        this.delivery = delivery;
        this.rate = rate;
        this.clock = clock;
        this.contexts = contexts;
    }

    @GetMapping("/auth/{page}")
    String page(@PathVariable String page, HttpServletRequest request, Model model) {
        if (!PAGES.contains(page)) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
        if (page.equals("enroll") || page.equals("mfa")) {
            Pending pending = pending(request);
            if (pending == null || page.equals("enroll") != (pending.enrollment() != null)) return "redirect:/auth/login";
            if (pending.enrollment() != null) showKey(model, pending.enrollment(), pending.owner());
        }
        return screen(page, model, null);
    }

    @PostMapping("/auth/{action}")
    String auth(@PathVariable String action, @RequestParam(defaultValue="") String email,
                @RequestParam(defaultValue="") String password, @RequestParam(defaultValue="") String token,
                @RequestParam(defaultValue="") String code, HttpServletRequest request, HttpServletResponse response, Model model) {
        rate.check("auth:" + request.getRemoteAddr(), 35);
        rate.check("auth:" + action + ":" + request.getRemoteAddr(), 10);
        try {
            return switch (action) {
                case "register" -> {
                    String normalized = Accounts.email(email);
                    accounts.register(normalized, password);
                    delivery.issue(normalized, "VERIFY");
                    yield screen("verify", model, GENERIC);
                }
                case "resend", "forgot" -> {
                    String normalized = normalizedOrEmpty(email);
                    rate.check(action + ":" + HexFormat.of().formatHex(Secrets.hash(normalized)), 3);
                    delivery.issue(normalized, action.equals("resend") ? "VERIFY" : "RESET");
                    yield screen(action.equals("resend") ? "verify" : "reset", model, GENERIC);
                }
                case "verify" -> accounts.verify(token.strip(), password) ? screen("login", model, "Email verified. Sign in to continue.")
                    : screen("verify", model, "The code is invalid or expired.");
                case "login" -> login(email, password, request, model);
                case "enroll", "mfa" -> complete(action, code.strip(), request, response, model);
                case "reset" -> accounts.reset(token.strip(), password, code.strip())
                    ? screen("login", model, "Password updated. Sign in again.")
                    : screen("reset", model, "The code or second factor is invalid or expired.");
                default -> throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
            };
        } catch (IllegalArgumentException e) {
            return screen(PAGES.contains(action) ? action : "login", model, e.getMessage());
        }
    }

    private static String normalizedOrEmpty(String email) {
        try { return Accounts.email(email); }
        catch (IllegalArgumentException e) { return ""; }
    }

    private String login(String email, String password, HttpServletRequest request, Model model) {
        String normalized = normalizedOrEmpty(email);
        rate.check("login-id:" + HexFormat.of().formatHex(Secrets.hash(normalized)), 6);
        Accounts.Owner owner = accounts.passwordLogin(normalized, password);
        if (owner == null) return screen("login", model, "Sign-in failed. Check your details and email verification.");
        request.getSession().invalidate();
        SecurityContextHolder.clearContext();
        boolean enroll = owner.mfa() == null;
        request.getSession(true).setAttribute("pending", new Pending(owner.id(), owner.version(), clock.instant().plusSeconds(300),
            enroll ? Secrets.random(20) : null));
        return enroll ? "redirect:/auth/enroll" : "redirect:/auth/mfa";
    }

    private Pending pending(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null && session.getAttribute("pending") instanceof Pending pending) {
            if (clock.instant().isBefore(pending.until())) return pending;
            session.removeAttribute("pending");
        }
        return null;
    }

    private String complete(String action, String code, HttpServletRequest request, HttpServletResponse response, Model model) {
        Pending pending = pending(request);
        if (pending == null || action.equals("enroll") != (pending.enrollment() != null)) return "redirect:/auth/login";
        rate.check("mfa:" + pending.owner(), 6);
        List<String> recovery = pending.enrollment() == null ? List.of()
            : accounts.enroll(pending.owner(), pending.version(), pending.enrollment(), code);
        boolean verified = pending.enrollment() == null ? accounts.secondFactor(pending.owner(), pending.version(), code) : !recovery.isEmpty();
        if (!verified) {
            if (pending.enrollment() != null) showKey(model, pending.enrollment(), pending.owner());
            return screen(action, model, "That code is invalid, expired or already used.");
        }
        Security.signIn(new Security.Identity(pending.owner(), pending.version(), clock.instant()), request, response, contexts);
        if (recovery.isEmpty()) return "redirect:/dashboard";
        model.addAttribute("codes", recovery);
        return screen("recovery", model, null);
    }

    @GetMapping("/profile")
    String profile(@AuthenticationPrincipal Security.Identity identity, Model model) {
        model.addAttribute("owner", accounts.owner(identity.owner()));
        return screen("profile", model, null);
    }

    @PostMapping("/profile")
    String profileSave(@AuthenticationPrincipal Security.Identity identity, @RequestParam(defaultValue="") String name,
                       @RequestParam(defaultValue="") String employment, @RequestParam(defaultValue="") String income, Model model) {
        try { accounts.profile(identity, name, employment, income); }
        catch (IllegalArgumentException e) {
            model.addAttribute("owner", accounts.owner(identity.owner()));
            return screen("profile", model, e.getMessage());
        }
        return "redirect:/dashboard";
    }

    @GetMapping({"/settings", "/account/delete"})
    String settings(HttpServletRequest request, Model model) {
        return screen(request.getRequestURI().endsWith("/delete") ? "delete" : "settings", model, null);
    }

    @GetMapping("/settings/factor")
    String newFactor(@AuthenticationPrincipal Security.Identity identity, HttpServletRequest request, Model model) {
        byte[] key = Secrets.random(20);
        request.getSession().setAttribute("replacement-factor", new Pending(identity.owner(), identity.version(), clock.instant().plusSeconds(300), key));
        showKey(model, key, identity.owner());
        return screen("replace", model, null);
    }

    @PostMapping("/settings/factor")
    String replace(@AuthenticationPrincipal Security.Identity identity, @RequestParam String password, @RequestParam String code,
                   @RequestParam String newCode, HttpServletRequest request, Model model) {
        rate.check("sensitive:" + identity.owner(), 6);
        if (!(request.getSession().getAttribute("replacement-factor") instanceof Pending pending)
            || !pending.owner().equals(identity.owner()) || pending.version() != identity.version() || !clock.instant().isBefore(pending.until())) {
            return "redirect:/settings/factor";
        }
        List<String> codes = accounts.replaceFactor(identity, password, code.strip(), pending.enrollment(), newCode.strip());
        if (codes.isEmpty()) {
            showKey(model, pending.enrollment(), identity.owner());
            return screen("replace", model, "The password or verification codes could not be confirmed.");
        }
        end(request);
        model.addAttribute("codes", codes);
        model.addAttribute("signedOut", true);
        return screen("recovery", model, null);
    }

    @PostMapping({"/settings/password", "/account/delete"})
    String sensitive(@AuthenticationPrincipal Security.Identity identity, @RequestParam String password, @RequestParam String code,
                     @RequestParam(defaultValue="") String newPassword, @RequestParam(defaultValue="") String confirmation,
                     HttpServletRequest request, Model model) {
        rate.check("sensitive:" + identity.owner(), 6);
        boolean deleting = request.getRequestURI().endsWith("/delete");
        String page = deleting ? "delete" : "settings";
        if (deleting && !"DELETE".equals(confirmation)) return screen(page, model, "Type DELETE to confirm.");
        try { if (!deleting) Accounts.passwordPolicy(newPassword); }
        catch (IllegalArgumentException e) { return screen(page, model, e.getMessage()); }
        if (!accounts.secureAction(identity, password, code.strip(), deleting ? null : newPassword))
            return screen(page, model, "The password or second factor could not be confirmed.");
        end(request);
        return deleting ? screen("deleted", model, null) : "redirect:/auth/login";
    }

    @PostMapping("/logout/everywhere")
    String everywhere(@AuthenticationPrincipal Security.Identity identity, HttpServletRequest request) {
        accounts.logoutEverywhere(identity);
        end(request);
        return "redirect:/";
    }

    private static void end(HttpServletRequest request) {
        request.getSession().invalidate();
        SecurityContextHolder.clearContext();
    }

    private void showKey(Model model, byte[] key, UUID id) {
        Accounts.Owner owner = accounts.owner(id);
        if (owner == null) return;
        String secret = Secrets.base32(key);
        model.addAttribute("key", secret);
        try {
            String label = URLEncoder.encode(owner.email(), StandardCharsets.UTF_8).replace("+", "%20");
            var bits = new QRCodeWriter().encode("otpauth://totp/Financial%20Mirror:" + label + "?secret=" + secret
                + "&issuer=Financial%20Mirror&algorithm=SHA1&digits=6&period=30", BarcodeFormat.QR_CODE, 200, 200);
            BufferedImage image = new BufferedImage(bits.getWidth(), bits.getHeight(), BufferedImage.TYPE_BYTE_BINARY);
            for (int y = 0; y < bits.getHeight(); y++) for (int x = 0; x < bits.getWidth(); x++)
                image.setRGB(x, y, bits.get(x, y) ? 0xff000000 : 0xffffffff);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ImageIO.write(image, "png", output);
            model.addAttribute("qr", "data:image/png;base64," + Base64.getEncoder().encodeToString(output.toByteArray()));
        } catch (Exception e) { throw new IllegalStateException("Could not create enrollment QR", e); }
    }

    private static String screen(String page, Model model, String message) {
        model.addAttribute("page", page);
        model.addAttribute("message", message);
        return "auth";
    }
}
