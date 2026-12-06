package com.isixs.paceon.api.common.auth;

/**
 * 인증 모듈과 기능 API 사이의 연결점입니다.
 * 인증 구현은 JWT에서 내부 사용자 ID를 꺼내 이 인터페이스를 구현합니다.
 */
public interface CurrentUserProvider {

    Integer currentUserId();
}
