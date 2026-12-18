import {Component} from '@angular/core';
import {TuiButton} from '@taiga-ui/core';

@Component({
    standalone: true,
    imports: [TuiButton],
    template: '<button tuiButton size="m" appearance="primary">Save</button>',
})
export class SmokeButton {}
