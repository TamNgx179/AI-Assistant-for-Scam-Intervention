package com.scamintervention.platform.features.auth.dto;

/** Review web session: the access token only. The refresh token travels in the HttpOnly cookie, never in a body. */
public record WebSessionResponse(String tokenType, String accessToken, long accessTokenExpiresIn, TokenResponse.UserSummary user) {

    public static WebSessionResponse of(TokenResponse tokens) {
        return new WebSessionResponse(tokens.tokenType(), tokens.accessToken(), tokens.accessTokenExpiresIn(), tokens.user());
    }

    @Override
    public String toString() {
        return "WebSessionResponse[user=" + user + ", accessToken=***]";
    }
}
