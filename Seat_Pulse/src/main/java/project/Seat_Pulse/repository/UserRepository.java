package project.Seat_Pulse.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import project.Seat_Pulse.Entity.User;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    User findByUserName(String userName);

    User findByEmailId(String emailId);

    Optional<User> findFirstByEmailIdIgnoreCase(String emailId);

    boolean existsByEmailId(String emailId);
}