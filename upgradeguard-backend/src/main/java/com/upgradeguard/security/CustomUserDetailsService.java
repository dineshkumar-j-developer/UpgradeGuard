package com.upgradeguard.security;

import com.upgradeguard.identity.entity.User;
import com.upgradeguard.identity.repository.UserRepository;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;

    public CustomUserDetailsService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        User user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        return toAuthenticatedUser(user);
    }

    /**
     * Loads a user by immutable primary-key UUID (UG-SEC-008) so JWT authentication
     * binds to the immutable {@code sub} claim rather than mutable email lookups.
     */
    public AuthenticatedUser loadUserById(UUID userId) throws UsernameNotFoundException {
        if (userId == null) {
            throw new UsernameNotFoundException("User id is missing");
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        return toAuthenticatedUser(user);
    }

    private AuthenticatedUser toAuthenticatedUser(User user) {
        return new AuthenticatedUser(
                user.getId(),
                user.getEmail(),
                user.getPasswordHash(),
                user.getDisplayName(),
                user.getRole(),
                "ACTIVE".equals(user.getStatus())
        );
    }
}
