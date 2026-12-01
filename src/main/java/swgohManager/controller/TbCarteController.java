package swgohManager.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;
import swgohManager.service.TbCarteService;

@RestController
@RequiredArgsConstructor
public class TbCarteController {
    private final TbCarteService tbCarteService;

    @GetMapping("/api/tb-events/carte")
    public TbCarteService.CarteRound carte(@RequestParam Long tbId, @RequestParam int round) {
        return tbCarteService.carte(tbId, round);
    }
}