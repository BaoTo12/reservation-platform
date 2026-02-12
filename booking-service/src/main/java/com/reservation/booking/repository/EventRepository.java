package com.reservation.booking.repository;

import com.reservation.booking.entity.Event;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface EventRepository extends JpaRepository<Event, Integer> {
    List<Event> findByEventDateAfterAndStatus(LocalDateTime date, String status);

    List<Event> findByEventDateAfterOrderByEventDateAsc(LocalDateTime date);
}
