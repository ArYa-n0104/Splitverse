package app.splitmint.config;

import app.splitmint.common.Currencies;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

@Controller
public class WebController {

    /** Client-side routes (no dot in the path, not /api) all load the single-page app. */
    @GetMapping({"/{a:(?!api$|actuator$|assets$)[^.]*}",
                 "/{a:(?!api$|actuator$|assets$)[^.]*}/{b:[^.]*}",
                 "/{a:(?!api$|actuator$|assets$)[^.]*}/{b:[^.]*}/{c:[^.]*}"})
    public String spa() {
        return "forward:/index.html";
    }

    @GetMapping("/api/meta/currencies")
    @ResponseBody
    public List<Currencies.Info> currencies() {
        return Currencies.all();
    }
}
