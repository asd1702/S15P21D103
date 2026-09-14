package com.ssafy._dollars.domain.ibs.service;

import com.ssafy._dollars.domain.investment_bank.dto.response.IbsResponse;
import com.ssafy._dollars.domain.investment_bank.entity.Ibs;
import com.ssafy._dollars.domain.investment_bank.repository.IbsRepository;
import com.ssafy._dollars.domain.investment_bank.service.IbsService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class IbsServiceTest {

    @Mock
    IbsRepository ibsRepository;

    @InjectMocks
    IbsService ibsService;

    @Test
    @DisplayName("증권사 목록을 IbsResponse 로 변환해 반환한다")
    void getIbs_returnsMappedList() {
        // given
        given(ibsRepository.findAll()).willReturn(List.of(
                Ibs.builder().id(1).name("한국투자증권").build(),
                Ibs.builder().id(2).name("키움증권").build()
        ));

        // when
        List<IbsResponse> result = ibsService.getIbs();

        // then
        assertThat(result).hasSize(2);
        assertThat(result.get(0).getId()).isEqualTo(1);
        assertThat(result.get(0).getName()).isEqualTo("한국투자증권");
        assertThat(result.get(1).getName()).isEqualTo("키움증권");
    }

    @Test
    @DisplayName("증권사가 없으면 빈 목록을 반환한다")
    void getIbs_empty() {
        given(ibsRepository.findAll()).willReturn(List.of());

        List<IbsResponse> result = ibsService.getIbs();

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("리포지토리 예외는 그대로 전파된다")
    void getIbs_repositoryFails() {
        given(ibsRepository.findAll()).willThrow(new DataAccessResourceFailureException("DB down"));

        assertThatThrownBy(() -> ibsService.getIbs())
                .isInstanceOf(DataAccessResourceFailureException.class);
    }
}