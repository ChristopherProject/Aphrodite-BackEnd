package it.adrian.code.web.security;

import it.adrian.code.service.CallService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Every signed-in view can receive a call, including feeds and settings. */
@ControllerAdvice(basePackages = "it.adrian.code.web.controller.web")
@RequiredArgsConstructor
public class CallViewAdvice {
    private final CallService calls;

    @ModelAttribute("callRingSeconds")
    public int ringSeconds() {
        return calls.ringSeconds();
    }
}
