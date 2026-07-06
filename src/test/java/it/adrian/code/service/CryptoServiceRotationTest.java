package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CryptoServiceRotationTest {

    @Test
    void readAcceptsPreviousSecretDuringGraceRotation() {
        AphroditeProperties props = new AphroditeProperties();
        props.getJwt().setSecret("old-signing-key-with-enough-length!!");

        CryptoService crypto = new CryptoService(props);
        String signed = crypto.sign("{\"test\":\"payload\"}");

        props.getJwt().setSecret("new-signing-key-with-enough-length!!");
        props.getJwt().setPreviousSecret("old-signing-key-with-enough-length!!");

        CryptoService rotated = new CryptoService(props);
        assertEquals("{\"test\":\"payload\"}", rotated.read(signed));
    }
}
