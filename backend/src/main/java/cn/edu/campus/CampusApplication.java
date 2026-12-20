package cn.edu.campus;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class CampusApplication {
    public static void main(String[] args) {
        org.h2.store.fs.FilePath.register(new cn.edu.campus.common.CampusFilePath());
        SpringApplication.run(CampusApplication.class, args);
    }
}
