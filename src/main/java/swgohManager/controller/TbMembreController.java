package swgohManager.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;
import swgohManager.service.TbMembreService;

@RestController
@RequiredArgsConstructor
public class TbMembreController {
    private final TbMembreService tbMembreService;

    @GetMapping("/api/tb-membres")
    public TbMembreService.Reponse membres(@RequestParam(defaultValue = "10") int nb,
                                           @RequestParam(required = false) Integer round,
                                           @RequestParam(required = false) String planete) {
        return tbMembreService.bilanMembres(nb, round, planete);
    }
}