import com.ailbb.ajj.entity.$ConnConfiguration;
import com.ailbb.ajj.entity.$Progress;
import com.ailbb.ajj.entity.$Result;
import com.ailbb.alt.$;

import java.util.ArrayList;
import java.util.List;

/*
 * Created by Wz on 8/13/2019.
 */
public class SSHTest {
    public static void main(String[] args) {
        $.enableDebug();
        List<String> ips = new ArrayList<>();
//        ips.add("192.168.0.2	  ");
//        ips.add("192.168.0.3	  ");
        ips.add("192.168.0.4	  ");
//        ips.add("192.168.0.5	  ");
//
        String createUser = "demo_user";
        String passwd = "demo_password";

        $ConnConfiguration connConfigurationFtp = new $ConnConfiguration()
                .setIp(ips)
                .setUsername(createUser)
                .setPassword(passwd)
                .setPort(22)
                ;

        getConnConfigurationSudo(ips);

//        install(getConnConfigurationSudo(ips), connConfigurationFtp);
    }

    /**
     * 获取sudo用户
     * @param ips
     * @return
     */
    private static $ConnConfiguration getConnConfigurationSudo(List<String> ips){

        $ConnConfiguration connConfigurationLinux = new $ConnConfiguration()
                .setIp(ips)
                .setUsername("root")
                .setPassword("demo_root_password")
                .setPort(22)
                ;

        $ConnConfiguration connConfigurationSudo = new $ConnConfiguration()
                .setIp(ips)
                .setUsername("demo_sudo_user")
                .setPassword("demo_sudo_password")
                .setPort(22)
                ;

        if(!linuxAddSudoUser(connConfigurationLinux, connConfigurationSudo)) {
            $.warn("创建sudo用户失败，程序退出！");
        }

        return connConfigurationSudo;
    }

    /**
     * 安装逻辑
     * @param connConfigurationLinux
     * @param connConfigurationFtp
     * @return
     */
    private static $Result install($ConnConfiguration connConfigurationLinux, $ConnConfiguration connConfigurationFtp){
        $Result rs = $.result();

        if(!linuxAddSudoUser(connConfigurationLinux, connConfigurationFtp)) {
            return rs.setSuccess(false).addMessage("无法创建用户，用户不存在！");
        }

//        rs = ftpCmd(connConfigurationFtp, "/opt/demo/release/demo-agent-v1.0.0");
        rs = ftpCmd(connConfigurationFtp, "/home/demo/demo-agent-release-v1.0.0.tar.gz", "/home/"+connConfigurationFtp.getUsername());

        if(!rs.isSuccess()) return rs;

        linuxTar(connConfigurationFtp, "/home/"+connConfigurationFtp.getUsername()+"/demo-agent-release-v1.0.0.tar.gz");

        $ConnConfiguration kafkaConn = new $ConnConfiguration().setIp("192.168.0.100").setPort(9092);
        $ConnConfiguration mysqlConn = new $ConnConfiguration().setUrl("jdbc:mysql://192.168.0.200:3306/demo_db?characterEncoding=utf-8&characterSetResults=utf8&autoReconnect=true&useSSL=false&allowMultiQueries=true")
                .setUsername("demo_db_user").setPassword("demo_db_password");

        rs = linuxRunAgent(connConfigurationFtp, kafkaConn, mysqlConn, "/home/"+connConfigurationFtp.getUsername()+"/demo-agent-release-v1.0.0");

        return rs;
    }

    /**
     * ftp拷贝文件
     * @param connConfigurationFtp
     * @param filePath
     * @param targetPath
     * @return
     */
    private static $Result ftpCmd($ConnConfiguration connConfigurationFtp, String filePath, String targetPath) {
        $Result rs = $.result();

        $.info("拷贝文件"+filePath+" 到 "+connConfigurationFtp.getIp()+":/home/"+connConfigurationFtp.getUsername());

        $.ftp.init(connConfigurationFtp);

        $.async(()->{
            while (!$.ftp.getProgress().isEnd()) {
                $Progress progress = $.ftp.getProgress();
                $.info("Transferred("+(progress.getUsedTime()/1000) + "--" + $.doubled.toDouble(progress.getFinish(),2)+"%--"+$.unit.convert(progress.getSpeed())+"/s): " + progress.getCurrent() + " bytes / " + progress.getTotal() + " bytes");
                if(!$.isEmptyOrNull(progress.getChilds())) progress.getChilds().forEach(p -> {
                    $.debug("[Sub Progress] -- Transferred("+(progress.getUsedTime()/1000) + "--" + $.doubled.toDouble(p.getFinish(),2)+"%--"+$.unit.convert(p.getSpeed())+"/s): " + p.getCurrent() + " bytes / " + p.getTotal() + " bytes");
                });
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                }
            }
        });

        rs = $.ftp.sftp($.getFile(filePath), targetPath);

        return rs;
    }

    /**
     * 使用高级权限用户，新增sudo用户
     * @param connConfigurationLinux
     * @param connConfigurationFtp
     * @return
     */
    private static boolean linuxAddSudoUser($ConnConfiguration connConfigurationLinux, $ConnConfiguration connConfigurationFtp) {
        $.linux.init(connConfigurationLinux);

        String createUser = connConfigurationFtp.getUsername();
        String createUserPasswd = connConfigurationFtp.getPassword();

        $.info("判断用户是否存在？");
        boolean exist = $.linux.existUser(createUser);
        if(!exist) {
            $.info("用户不存在，添加Sudo用户："+createUser);
            $.linux.addSudoUser(createUser);
        }

        $.info("获取用户成功，修改密码为："+createUserPasswd);
        $.linux.passwdUser(createUser, createUserPasswd);

        return $.linux.existUser(createUser);
    }

    /**
     * 解压Tar包
     * @param connConfigurationFtp
     * @param filePath
     * @return
     */
    private static $Result linuxTar($ConnConfiguration connConfigurationFtp, String filePath) {
        $Result rs = $.result();

        $.linux.init(connConfigurationFtp);

        String createUser = connConfigurationFtp.getUsername();
//
        $.linux.chmodR("/home/"+createUser+"", 755);
        $.linux.executeCmd("tar -zxvf "+filePath+" "+" -C /home/"+createUser+"");
        $.linux.chmodR("/home/"+createUser+"", 755);

        return rs;
    }

    /**
     * 运行Agent部署程序
     * @param connConfigurationFtp
     * @param filePath
     * @return
     */
    private static $Result linuxRunAgent(
            $ConnConfiguration connConfigurationFtp,
            $ConnConfiguration kafkaConn,
            $ConnConfiguration mysqlConn,
            String filePath
    ) {
        $Result rs = $.result();

        $.linux.init(connConfigurationFtp);

        rs = $.linux.executeCmdSudo("cd "+filePath, "sh deploy.sh"
                + String.format(" --kafka-servers %s:%s ", kafkaConn.getIp(), kafkaConn.getPort())
                + String.format(" --mysql-url '%s' ", mysqlConn.getUrl())
                + String.format(" --mysql-user %s ", mysqlConn.getUsername())
                + String.format(" --mysql-passwd %s", mysqlConn.getPassword())
        );

        return rs;
    }
}
