package com.lifemetrics.backend.repository;

import com.lifemetrics.backend.entity.RideTrainingGoal;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RideTrainingGoalRepository extends JpaRepository<RideTrainingGoal, Long> {

    Optional<RideTrainingGoal> findTopByUserIdAndStatusOrderByIdDesc(Long userId, String status);

    List<RideTrainingGoal> findByUserIdAndStatus(Long userId, String status);
}
