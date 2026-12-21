package com.dsgp;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.io.Console;
import java.util.Arrays;

/**
 * Utility to hash a provided password via console prompt or argument.
 */
public class PasswordGenerator {

    public static void main(String[] args) {
        String rawPassword = resolvePassword(args);
        if (rawPassword == null || rawPassword.isBlank()) {
            System.err.println("Usage: pass password via interactive console or command-line argument.");
            return;
        }

        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        System.out.println(encoder.encode(rawPassword));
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