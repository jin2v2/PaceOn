package com.isixs.paceon.api.auth.controller;

import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.isixs.paceon.api.auth.service.GoogleAuthService;
import com.isixs.paceon.api.auth.service.LogoutAuthService;
import com.isixs.paceon.api.auth.service.RefreshAuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class AuthControllerTest {
    @Mock GoogleAuthService googleAuth;
    @Mock RefreshAuthService refreshAuth;
    @Mock LogoutAuthService logoutAuth;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(googleAuth, refreshAuth, logoutAuth)).build();
    }

    @Test
    void logoutReturnsNoContentWithoutResponseBody() throws Exception {
        mvc.perform(post("/api/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refresh_token\":\"refresh\",\"device_id\":\"device\"}"))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(logoutAuth).logout(org.mockito.ArgumentMatchers.any());
    }
}
