package swgohManager.controller.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PagesLegalesController {

    @GetMapping("/regles-confidentialite")
    public String confidentialite() {
        return "regles-confidentialite";
    }

    @GetMapping("/conditions-utilisation")
    public String conditions() {
        return "conditions-utilisation";
    }
}