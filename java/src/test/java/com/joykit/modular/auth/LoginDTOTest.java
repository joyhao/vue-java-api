package com.joykit.modular.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.joykit.modular.auth.dto.LoginDTO;
import com.joykit.modular.auth.service.AuthService;
import org.junit.jupiter.api.Test;

class LoginDTOTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void missingClientTypeDefaultsToWeb() throws Exception {
        LoginDTO dto = mapper.readValue(
                "{\"account\":\"alice\",\"password\":\"password123\"}", LoginDTO.class);
        assertEquals(AuthService.ClientType.WEB, dto.clientType());
    }

    @Test
    void explicitClientTypeIsPreserved() throws Exception {
        LoginDTO dto = mapper.readValue(
                "{\"account\":\"alice\",\"password\":\"password123\",\"clientType\":\"APP\"}", LoginDTO.class);
        assertEquals(AuthService.ClientType.APP, dto.clientType());
    }

    @Test
    void explicitNullAlsoDefaultsToWeb() {
        assertEquals(AuthService.ClientType.WEB, new LoginDTO("alice", "password123", null).clientType());
    }
}
