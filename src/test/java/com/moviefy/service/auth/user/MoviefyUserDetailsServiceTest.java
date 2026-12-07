package com.moviefy.service.auth.user;

import com.moviefy.database.model.entity.user.AppUser;
import com.moviefy.database.model.entity.user.UserRole;
import com.moviefy.database.repository.user.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("MoviefyUserDetailsService – зареждане на потребител при вход")
class MoviefyUserDetailsServiceTest {

    @Mock
    private UserRepository userRepository;
    @InjectMocks
    private MoviefyUserDetailsService service;

    private static AppUser user(boolean verified, UserRole... roles) {
        AppUser user = new AppUser();
        user.setEmail("john@example.com");
        user.setPasswordHash("HASH");
        user.setEmailVerified(verified);
        user.setRoles(Set.of(roles));
        return user;
    }

    @Test
    void rolesAreMappedToSpringAuthorities() {
        when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(user(true, UserRole.USER, UserRole.ADMIN)));

        UserDetails details = service.loadUserByUsername("john@example.com");

        assertThat(details.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_USER", "ROLE_ADMIN");
        assertThat(details.isEnabled()).isTrue();
        assertThat(details.getPassword()).isEqualTo("HASH");
    }

    @Test
    void unverifiedUserIsDisabled() {
        when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(user(false, UserRole.USER)));

        assertThat(service.loadUserByUsername("john@example.com").isEnabled()).isFalse();
    }

    @Test
    void loginEmailIsCaseInsensitive() {
        when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(user(true, UserRole.USER)));

        assertThat(service.loadUserByUsername("  John@EXAMPLE.com").getUsername()).isEqualTo("john@example.com");
    }

    @Test
    void unknownUserIsRejected() {
        when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.loadUserByUsername("ghost@example.com"))
                .isInstanceOf(UsernameNotFoundException.class);
    }
}
