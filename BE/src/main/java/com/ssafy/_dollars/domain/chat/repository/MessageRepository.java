package com.ssafy._dollars.domain.chat.repository;

import com.ssafy._dollars.domain.chat.entity.Message;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface MessageRepository extends JpaRepository<Message, Long> {

    Slice<Message> findByChatIdAndDeletedFalseAndIdLessThanOrderByIdDesc(
            Long chatId,
            Long cursor,
            Pageable pageable
    );

    @Query("""
            select m
            from Message m
            where m.chatId = :chatId
              and m.deleted = false
              and m.id < :beforeMessageId
            order by m.id desc
            """)
    List<Message> findRecentForContext(
            @Param("chatId") Long chatId,
            @Param("beforeMessageId") Long beforeMessageId,
            Pageable pageable
    );
}
