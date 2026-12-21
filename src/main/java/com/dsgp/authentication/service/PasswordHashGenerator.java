package com.dsgp.authentication.service;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.io.Console;
import java.util.Arrays;

/**
 * Interactive developer utility for generating BCrypt password hashes
 * without hardcoding or printing plaintext secrets.
 */
public class PasswordHashGenerator {

    public static void main(String[] args) {
        String rawPassword = resolvePassword(args);
        if (rawPassword == null || rawPassword.isBlank()) {
            System.err.println("Usage: pass password via interactive console or command-line argument.");
            return;
        }

        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(10);
        System.out.println("BCrypt Hash: " + encoder.encode(rawPassword));
    }

    private static String resolvePassword(String[] args) {
        Console console = System.console();
        if (console != null) {
            char[] input = console.readPassword("Enter password to hash: ");
            if (input == null) {
                return null;
            }
            String value = new String(input);
            Arrays.fill(input, '\0');
            return value;
        }
        return args.length > 0 ? args[0] : System.getenv("DSGP_HASH_INPUT");
    }
}