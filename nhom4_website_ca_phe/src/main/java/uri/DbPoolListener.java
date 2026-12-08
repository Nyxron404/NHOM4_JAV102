package uri;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;

/** Tomcat tắt / redeploy: đóng pool kết nối DB (08/12) để Supabase không giữ kết nối treo */
@WebListener
public class DbPoolListener implements ServletContextListener {
    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        DBConnect.shutdown();
    }
}
