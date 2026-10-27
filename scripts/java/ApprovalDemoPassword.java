import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
class ApprovalDemoPassword {
    public static void main(String[] args) {
        String password=System.getenv("APPROVAL_DEMO_PASSWORD");
        if(password==null||password.length()<16) throw new IllegalArgumentException("Explicit demo password required");
        System.out.print(new BCryptPasswordEncoder(12).encode(password));
    }
}
